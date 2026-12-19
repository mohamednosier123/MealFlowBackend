package com.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/**
 * Proves the V1600 policies against a real PostgreSQL. The container user is a superuser (who bypasses RLS by design), so the
 * checks switch to an ordinary role, exactly like the application role a production database should use.
 */
@SpringBootTest(properties = {"app.security.jwt.secret=test-secret-test-secret-test-secret-0123", "app.rls.enabled=true"})
@Import(TestcontainersConfig.class)
class RowLevelSecurityTests {

    @Autowired DataSource dataSource;

    @Test
    void aTenantOnlySeesAndWritesItsOwnRows() throws Exception {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        String marker = "rls-" + UUID.randomUUID();
        try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
            c.setAutoCommit(false);                       // nothing this test inserts is ever committed
            st.execute("do $$ begin if not exists (select from pg_roles where rolname='rls_probe') then create role rls_probe nologin; end if; end $$");
            st.execute("grant usage on schema vendor to rls_probe");
            st.execute("grant select, insert on vendor.vendors to rls_probe");
            insertVendor(c, a, marker + "-a");
            insertVendor(c, b, marker + "-b");

            st.execute("set role rls_probe");
            try {
                setTenant(c, a.toString(), "off");
                assertThat(countVisible(c, marker)).isEqualTo(1);
                setTenant(c, b.toString(), "off");
                assertThat(countVisible(c, marker)).isEqualTo(1);
                setTenant(c, "", "off");
                assertThat(countVisible(c, marker)).isZero();                 // no tenant and no bypass: nothing is visible

                setTenant(c, a.toString(), "off");
                assertThatThrownBy(() -> insertVendor(c, b, marker + "-forged"))   // writing into another tenant is refused
                        .isInstanceOf(SQLException.class);
            } finally {
                c.rollback();
                st.execute("reset role");
            }
        }
    }

    private static void setTenant(Connection c, String tenant, String bypass) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("select set_config('app.tenant_id', ?, false), set_config('app.bypass_rls', ?, false)")) {
            ps.setString(1, tenant);
            ps.setString(2, bypass);
            ps.execute();
        }
    }

    private static void insertVendor(Connection c, UUID tenant, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("insert into vendor.vendors(id, tenant_id, name, type) values (?, ?, ?, 'RESTAURANT')")) {
            ps.setObject(1, UUID.randomUUID());
            ps.setObject(2, tenant);
            ps.setString(3, name);
            ps.executeUpdate();
        }
    }

    private static int countVisible(Connection c, String marker) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("select count(*) from vendor.vendors where name like ?")) {
            ps.setString(1, marker + "%");
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getInt(1); }
        }
    }
}
