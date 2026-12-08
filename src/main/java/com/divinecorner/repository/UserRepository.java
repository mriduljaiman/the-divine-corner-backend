package com.divinecorner.repository;

import com.divinecorner.entity.User;
import com.divinecorner.enums.UserRole;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<User, UUID> {
    Optional<User> findByEmail(String email);
    boolean existsByEmail(String email);
    boolean existsByPhone(String phone);
    Optional<User> findFirstByPhone(String phone);

    boolean existsByPhoneAndIdNot(String phone, UUID id);
    Page<User> findByRole(UserRole role, Pageable pageable);
    long countByRole(UserRole role);
    long countByRoleAndCreatedAtGreaterThanEqual(UserRole role, java.time.LocalDateTime from);

    /** Registered (non-admin) customers whose name or number contains q (LIKE %q%). */
    @Query("SELECT u FROM User u WHERE u.role <> com.divinecorner.enums.UserRole.ADMIN AND u.phone IS NOT NULL " +
            "AND (u.phone LIKE CONCAT('%', :q, '%') " +
            "OR LOWER(CONCAT(COALESCE(u.firstName, ''), ' ', COALESCE(u.lastName, ''))) LIKE LOWER(CONCAT('%', :q, '%')))")
    List<User> searchCustomers(@Param("q") String q, Pageable pageable);

    @Query("SELECT u.phone FROM User u WHERE u.role <> com.divinecorner.enums.UserRole.ADMIN AND u.phone IS NOT NULL")
    List<String> customerPhones();
}
