package com.divinecorner.service;

import com.divinecorner.dto.*;
import com.divinecorner.dto.UpdateProfileRequest;
import com.divinecorner.dto.response.PageResponse;
import com.divinecorner.dto.response.UserResponse;
import com.divinecorner.entity.User;
import com.divinecorner.enums.UserRole;
import com.divinecorner.exception.BadRequestException;
import com.divinecorner.exception.NotFoundException;
import com.divinecorner.repository.UserRepository;
import com.divinecorner.utils.TimeUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Transactional(readOnly = true)
    public UserResponse getProfile(UUID userId) {
        User user = findUserById(userId);
        return mapToUserResponse(user);
    }

    /**
     * The mobile number links a customer to their bills and loyalty points, so a customer may set it once
     * (required, unique) but never change it themselves — otherwise anyone could type another person's
     * number and see their points. The shop changes it from the admin panel when really needed.
     */
    private String profilePhone(User user, String requested) {
        String current = blankToNull(user.getPhone());
        if (current != null) {
            if (requested == null || requested.isBlank() || requested.trim().equals(current)) return current;
            String wanted = BillingService.normalizePhone(requested);
            String stored = BillingService.readStoredPhone(current);
            String have = stored != null ? stored : current;
            if (!wanted.equals(have)) {
                throw new BadRequestException("Mobile number can't be changed here. Please contact the shop to change it.");
            }
            return current;
        }
        String phone = BillingService.normalizePhone(requested);   // required when not set yet
        if (userRepository.existsByPhoneAndIdNot(phone, user.getId())) {
            throw new BadRequestException("This mobile number is already linked to another account");
        }
        return phone;
    }

    /** Admin: set or correct a customer's mobile number. */
    @Transactional
    public UserResponse setPhoneByAdmin(UUID userId, String rawPhone) {
        User user = findUserById(userId);
        String phone = BillingService.normalizePhone(rawPhone);
        if (userRepository.existsByPhoneAndIdNot(phone, userId)) {
            throw new BadRequestException("This mobile number is already linked to another account");
        }
        user.setPhone(phone);
        return mapToUserResponse(userRepository.save(user));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    @Transactional
    public UserResponse updateProfile(UUID userId, UpdateProfileRequest request) {
        User user = findUserById(userId);

        user.setFirstName(request.getFirstName());
        user.setLastName(request.getLastName());
        user.setPhone(profilePhone(user, request.getPhone()));
        user.setAddress(request.getAddress());
        user.setCity(request.getCity());
        user.setState(request.getState());
        user.setZipCode(request.getZipCode());
        user.setCountry(request.getCountry());

        user = userRepository.save(user);
        return mapToUserResponse(user);
    }

    @Transactional(readOnly = true)
    public PageResponse<UserResponse> getAllUsers(Pageable pageable) {
        Page<User> page = userRepository.findAll(pageable);
        return mapToPageResponse(page);
    }

    @Transactional(readOnly = true)
    public UserResponse getUserById(UUID userId) {
        User user = findUserById(userId);
        return mapToUserResponse(user);
    }

    @Transactional
    public void deleteUser(UUID userId) {
        User user = findUserById(userId);
        if (user.getRole() == UserRole.ADMIN) {
            throw new BadRequestException("Cannot delete admin user");
        }
        userRepository.delete(user);
    }

    @Transactional
    public UserResponse toggleUserStatus(UUID userId) {
        User user = findUserById(userId);
        if (user.getRole() == UserRole.ADMIN) {
            throw new BadRequestException("Admin accounts cannot be deactivated");
        }
        user.setActive(!user.getActive());
        user = userRepository.save(user);
        return mapToUserResponse(user);
    }

    private User findUserById(UUID userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new NotFoundException("User not found"));
    }

    private UserResponse mapToUserResponse(User user) {
        return UserResponse.builder()
                .id(user.getId())
                .email(user.getEmail())
                .firstName(user.getFirstName())
                .lastName(user.getLastName())
                .phone(user.getPhone())
                .address(user.getAddress())
                .city(user.getCity())
                .state(user.getState())
                .zipCode(user.getZipCode())
                .country(user.getCountry())
                .role(user.getRole().name())
                .active(user.getActive())
                .createdAt(TimeUtil.format(user.getCreatedAt()))
                .build();
    }

    private PageResponse<UserResponse> mapToPageResponse(Page<User> page) {
        return PageResponse.<UserResponse>builder()
                .content(page.getContent().stream().map(this::mapToUserResponse).toList())
                .page(page.getNumber())
                .size(page.getSize())
                .totalElements(page.getTotalElements())
                .totalPages(page.getTotalPages())
                .last(page.isLast())
                .build();
    }
}