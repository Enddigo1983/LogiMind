package ru.logimind;

import jakarta.persistence.*;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Optional;

@Entity
@Table(name = "users")
class Account {
    @Id Long id;
    @Column(name = "role_id", nullable = false) Long roleId;
    @Column(nullable = false) String username;
    @Column(name = "password_hash", nullable = false) String passwordHash;
    @Column(name = "full_name", nullable = false) String fullName;
    @Column(nullable = false) String email;
    @Column(nullable = false) boolean enabled;
    @Column(name = "created_at", nullable = false) Instant createdAt;
}

interface Accounts extends JpaRepository<Account, Long> {
    Optional<Account> findByUsername(String username);
}
