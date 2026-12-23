package kg.tulpar.identity.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import kg.tulpar.common.domain.enums.AccountStatus;
import kg.tulpar.common.domain.enums.Gender;
import kg.tulpar.common.domain.enums.UserRole;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "users")
public class UserEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, unique = true, length = 16)
    private String phone;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private UserRole role;

    @Column(name = "first_name", length = 80)
    private String firstName;

    @Column(name = "last_name", length = 80)
    private String lastName;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private Gender gender = Gender.UNSPECIFIED;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private AccountStatus status = AccountStatus.ACTIVE;

    @Column(name = "preferred_locale", nullable = false, length = 4)
    private String preferredLocale = "en";

    @Column(name = "rating_sum", nullable = false)
    private int ratingSum = 0;

    @Column(name = "rating_count", nullable = false)
    private int ratingCount = 0;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserEntity() {
    }

    public UserEntity(
            String phone,
            UserRole role,
            String firstName,
            String lastName,
            Gender gender,
            Instant now
    ) {
        this.phone = phone;
        this.role = role;
        this.firstName = firstName;
        this.lastName = lastName;
        this.gender = gender != null ? gender : Gender.UNSPECIFIED;
        this.status = AccountStatus.ACTIVE;
        this.preferredLocale = "en";
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getPhone() {
        return phone;
    }

    public UserRole getRole() {
        return role;
    }

    public String getFirstName() {
        return firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public Gender getGender() {
        return gender;
    }

    public AccountStatus getStatus() {
        return status;
    }

    public String getPreferredLocale() {
        return preferredLocale;
    }

    public int getRatingSum() {
        return ratingSum;
    }

    public int getRatingCount() {
        return ratingCount;
    }

    public double ratingAverage() {
        if (ratingCount == 0) {
            return 5.0;
        }
        return Math.round(((double) ratingSum / ratingCount) * 100.0) / 100.0;
    }

    public void updateProfile(String firstName, String lastName, String preferredLocale, Instant now) {
        if (firstName != null) {
            this.firstName = firstName;
        }
        if (lastName != null) {
            this.lastName = lastName;
        }
        if (preferredLocale != null) {
            this.preferredLocale = preferredLocale;
        }
        this.updatedAt = now;
    }

    public void setStatus(AccountStatus status, Instant now) {
        this.status = status;
        this.updatedAt = now;
    }

    public void addRating(int score, Instant now) {
        this.ratingSum += score;
        this.ratingCount += 1;
        this.updatedAt = now;
    }
}
