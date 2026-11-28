package com.divinecorner.controller;

import com.divinecorner.dto.*;
import com.divinecorner.dto.response.ApiResponse;
import com.divinecorner.dto.response.PageResponse;
import com.divinecorner.dto.response.UserResponse;
import com.divinecorner.service.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/admin/users")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminUserController {

    private final UserService userService;

    @GetMapping
    public ResponseEntity<PageResponse<UserResponse>> getAllUsers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ResponseEntity.ok(userService.getAllUsers(
                PageRequest.of(page, Math.min(size, 200), org.springframework.data.domain.Sort.by("createdAt").descending())));
    }

    @GetMapping("/{id}")
    public ResponseEntity<UserResponse> getUserById(@PathVariable UUID id) {
        return ResponseEntity.ok(userService.getUserById(id));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse> deleteUser(@PathVariable UUID id) {
        userService.deleteUser(id);
        return ResponseEntity.ok(ApiResponse.builder()
                .success(true)
                .message("User deleted successfully")
                .build());
    }

    /** Set or correct a customer's mobile number (customers can't change it themselves). */
    @PutMapping("/{id}/phone")
    public ResponseEntity<UserResponse> setPhone(@PathVariable UUID id, @RequestBody java.util.Map<String, String> body) {
        return ResponseEntity.ok(userService.setPhoneByAdmin(id, body.get("phone")));
    }

    @PutMapping("/{id}/toggle-status")
    public ResponseEntity<UserResponse> toggleUserStatus(@PathVariable UUID id) {
        return ResponseEntity.ok(userService.toggleUserStatus(id));
    }
}