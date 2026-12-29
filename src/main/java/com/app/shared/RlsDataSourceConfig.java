package com.app.shared;

import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * With {@code app.rls.enabled=true} every connection handed to the application is labelled with the current request's tenant
 * (or with the bypass flag when there is none: login, schedulers, migrations), which is what the row-level-security policies of
 * migration V1600 check. The labels are rewritten on every checkout, so a pooled connection never keeps a previous tenant.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.rls.enabled", havingValue = "true")
class RlsDataSourceConfig {

    @Bean
    static BeanPostProcessor rlsDataSourcePostProcessor() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                return bean instanceof DataSource ds && !(bean instanceof TenantLabelledDataSource) ? new TenantLabelledDataSource(ds) : bean;
            }
        };
    }

    static final class TenantLabelledDataSource extends DelegatingDataSource {
        TenantLabelledDataSource(DataSource target) { super(target); }

        @Override
        public Connection getConnection() throws SQLException { return label(super.getConnection()); }

        @Override
        public Connection getConnection(String username, String password) throws SQLException { return label(super.getConnection(username, password)); }

        @Override
        public PrintWriter getLogWriter() throws SQLException { return super.getLogWriter(); }

        private static Connection label(Connection c) throws SQLException {
            String tenant = TenantContext.current().map(Object::toString).orElse("");
            String bypass = tenant.isEmpty() ? "on" : "off";
            // executeQuery + next + close: the label statement returns a row, and leaving it half-read makes the next
            // statement on this pooled connection fail with "ResultSet not positioned properly".
            try (PreparedStatement ps = c.prepareStatement("select set_config('app.tenant_id', ?, false), set_config('app.bypass_rls', ?, false)")) {
                ps.setString(1, tenant);
                ps.setString(2, bypass);
                try (java.sql.ResultSet rs = ps.executeQuery()) {
                    rs.next();
                }
            } catch (SQLException e) {
                c.close();
                throw e;
            }
            return c;
        }
    }
}
