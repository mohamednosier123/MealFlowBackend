package com.app.identity.infrastructure;

import com.app.identity.Role;
import com.app.identity.domain.User;
import com.app.identity.domain.UserRepository;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Entity
@Table(schema = "identity", name = "users")
class UserEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(nullable = false) String email;
    @Column(name = "password_hash", nullable = false) String passwordHash;
    @Column(nullable = false) boolean active;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(schema = "identity", name = "user_roles", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "role", nullable = false)
    @Enumerated(EnumType.STRING)
    Set<Role> roles = new HashSet<>();

    protected UserEntity() {}

    static UserEntity from(User u) {
        UserEntity e = new UserEntity();
        e.id = u.id();
        e.tenantId = u.tenantId();
        e.email = u.email();
        e.passwordHash = u.passwordHash();
        e.active = u.active();
        e.roles = new HashSet<>(u.roles());
        return e;
    }

    User toDomain() {
        return new User(id, tenantId, email, passwordHash, roles, active);
    }
}

interface SpringDataUserRepository extends JpaRepository<UserEntity, UUID> {
    Optional<UserEntity> findByEmail(String email);
    boolean existsByEmail(String email);

    @org.springframework.data.jpa.repository.Query("select u from UserEntity u join u.roles r where u.tenantId = :tenantId and r = :role")
    java.util.List<UserEntity> findByTenantAndRole(@org.springframework.data.repository.query.Param("tenantId") UUID tenantId, @org.springframework.data.repository.query.Param("role") Role role);
}

@Repository
class JpaUserRepository implements UserRepository {
    private final SpringDataUserRepository jpa;

    JpaUserRepository(SpringDataUserRepository jpa) { this.jpa = jpa; }

    @Override public User save(User user) { return jpa.save(UserEntity.from(user)).toDomain(); }
    @Override public Optional<User> findById(UUID id) { return jpa.findById(id).map(UserEntity::toDomain); }
    @Override public Optional<User> findByEmail(String email) { return jpa.findByEmail(email).map(UserEntity::toDomain); }
    @Override public boolean existsByEmail(String email) { return jpa.existsByEmail(email); }
    @Override public java.util.List<User> findByTenantAndRole(UUID tenantId, Role role) { return jpa.findByTenantAndRole(tenantId, role).stream().map(UserEntity::toDomain).toList(); }
}
