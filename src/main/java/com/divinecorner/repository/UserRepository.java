package com.divinecorner.repository;

import com.divinecorner.entity.User;
import com.divinecorner.enums.UserRole;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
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
}