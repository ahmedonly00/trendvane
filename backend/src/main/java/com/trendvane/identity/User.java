package com.trendvane.identity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "users")
public class User {

    public enum Role { USER, ADMIN }

    @Id
    private UUID id;
    @Column(nullable = false, unique = true)
    private String email;
    @Column(name = "password_hash", nullable = false)
    private String passwordHash;
    @Column(name = "display_name", nullable = false)
    private String displayName;
    @Column(nullable = false)
    private String timezone;
    @Column(nullable = false)
    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    private Role role;
    @Column(nullable = false)
    private String status;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected User() {
    }

    User(String email, String passwordHash, String displayName, Role role) {
        this.id = UUID.randomUUID();
        this.email = email;
        this.passwordHash = passwordHash;
        this.displayName = displayName;
        this.timezone = "UTC";
        this.role = role;
        this.status = "ACTIVE";
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public UUID getId() { return id; }
    public String getEmail() { return email; }
    public String getDisplayName() { return displayName; }
    public String getTimezone() { return timezone; }
    public Role getRole() { return role; }
    public Instant getCreatedAt() { return createdAt; }
    String getPasswordHash() { return passwordHash; }
    boolean isActive() { return "ACTIVE".equals(status); }

    void changePassword(String hash) {
        this.passwordHash = hash;
        this.updatedAt = Instant.now();
    }

    void updateProfile(String displayName, String timezone) {
        if (displayName != null) this.displayName = displayName;
        if (timezone != null) this.timezone = timezone;
        this.updatedAt = Instant.now();
    }
}
