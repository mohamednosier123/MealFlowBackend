package com.app.company.infrastructure;

import com.app.company.domain.Company;
import com.app.company.domain.CompanyRepository;
import com.app.company.domain.Department;
import com.app.company.domain.DepartmentRepository;
import com.app.company.domain.Employee;
import com.app.company.domain.EmployeeRepository;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Entity
@Table(schema = "company", name = "companies")
class CompanyEntity {
    @Id UUID id;
    @Column(nullable = false) String name;
    @Column(nullable = false) boolean active;

    protected CompanyEntity() {}

    static CompanyEntity from(Company c) {
        CompanyEntity e = new CompanyEntity();
        e.id = c.id(); e.name = c.name(); e.active = c.active();
        return e;
    }
    Company toDomain() { return new Company(id, name, active); }
}

@Entity
@Table(schema = "company", name = "departments")
class DepartmentEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(nullable = false) String name;

    protected DepartmentEntity() {}

    static DepartmentEntity from(Department d) {
        DepartmentEntity e = new DepartmentEntity();
        e.id = d.id(); e.tenantId = d.tenantId(); e.name = d.name();
        return e;
    }
    Department toDomain() { return new Department(id, tenantId, name); }
}

@Entity
@Table(schema = "company", name = "employees")
class EmployeeEntity {
    @Id UUID id;
    @Column(name = "tenant_id", nullable = false) UUID tenantId;
    @Column(name = "user_id", nullable = false) UUID userId;
    @Column(name = "department_id") UUID departmentId;
    @Column(name = "full_name", nullable = false) String fullName;
    @Column(nullable = false) String email;
    @Column(nullable = false) boolean active;

    protected EmployeeEntity() {}

    static EmployeeEntity from(Employee x) {
        EmployeeEntity e = new EmployeeEntity();
        e.id = x.id(); e.tenantId = x.tenantId(); e.userId = x.userId(); e.departmentId = x.departmentId();
        e.fullName = x.fullName(); e.email = x.email(); e.active = x.active();
        return e;
    }
    Employee toDomain() { return new Employee(id, tenantId, userId, departmentId, fullName, email, active); }
}

interface SpringDataCompanyRepository extends JpaRepository<CompanyEntity, UUID> {}

interface SpringDataDepartmentRepository extends JpaRepository<DepartmentEntity, UUID> {
    Optional<DepartmentEntity> findByTenantIdAndId(UUID tenantId, UUID id);
    List<DepartmentEntity> findAllByTenantId(UUID tenantId);
    boolean existsByTenantIdAndName(UUID tenantId, String name);
}

interface SpringDataEmployeeRepository extends JpaRepository<EmployeeEntity, UUID> {
    Optional<EmployeeEntity> findByTenantIdAndId(UUID tenantId, UUID id);
    Optional<EmployeeEntity> findByTenantIdAndUserId(UUID tenantId, UUID userId);
    List<EmployeeEntity> findAllByTenantId(UUID tenantId);
}

@Repository
class JpaCompanyRepository implements CompanyRepository {
    private final SpringDataCompanyRepository jpa;
    JpaCompanyRepository(SpringDataCompanyRepository jpa) { this.jpa = jpa; }

    @Override public Company save(Company c) { return jpa.save(CompanyEntity.from(c)).toDomain(); }
    @Override public Optional<Company> findById(UUID id) { return jpa.findById(id).map(CompanyEntity::toDomain); }
}

@Repository
class JpaDepartmentRepository implements DepartmentRepository {
    private final SpringDataDepartmentRepository jpa;
    JpaDepartmentRepository(SpringDataDepartmentRepository jpa) { this.jpa = jpa; }

    @Override public Department save(Department d) { return jpa.save(DepartmentEntity.from(d)).toDomain(); }
    @Override public Optional<Department> findByTenantAndId(UUID t, UUID id) { return jpa.findByTenantIdAndId(t, id).map(DepartmentEntity::toDomain); }
    @Override public List<Department> findAllByTenant(UUID t) { return jpa.findAllByTenantId(t).stream().map(DepartmentEntity::toDomain).toList(); }
    @Override public boolean existsByTenantAndName(UUID t, String name) { return jpa.existsByTenantIdAndName(t, name); }
}

@Repository
class JpaEmployeeRepository implements EmployeeRepository {
    private final SpringDataEmployeeRepository jpa;
    JpaEmployeeRepository(SpringDataEmployeeRepository jpa) { this.jpa = jpa; }

    @Override public Employee save(Employee e) { return jpa.save(EmployeeEntity.from(e)).toDomain(); }
    @Override public Optional<Employee> findByTenantAndId(UUID t, UUID id) { return jpa.findByTenantIdAndId(t, id).map(EmployeeEntity::toDomain); }
    @Override public Optional<Employee> findByTenantAndUser(UUID t, UUID u) { return jpa.findByTenantIdAndUserId(t, u).map(EmployeeEntity::toDomain); }
    @Override public List<Employee> findAllByTenant(UUID t) { return jpa.findAllByTenantId(t).stream().map(EmployeeEntity::toDomain).toList(); }
}
