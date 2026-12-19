package com.app.identity.domain;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.app.identity.Role;
import com.app.shared.DomainException;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UserTests {

    @Test
    void userNeedsAtLeastOneRole() {
        assertThatThrownBy(() -> new User(UUID.randomUUID(), UUID.randomUUID(), "a@b.test", "hash", Set.of(), true))
                .isInstanceOf(DomainException.class);
    }

    @Test
    void userNeedsAnEmail() {
        assertThatThrownBy(() -> new User(UUID.randomUUID(), UUID.randomUUID(), " ", "hash", Set.of(Role.EMPLOYEE), true))
                .isInstanceOf(DomainException.class);
    }
}
