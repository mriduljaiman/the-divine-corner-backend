package com.divinecorner.controller;

import com.divinecorner.dto.*;
import com.divinecorner.dto.UpdateProfileRequest;
import com.divinecorner.dto.response.UserResponse;
import com.divinecorner.dto.loyalty.LoyaltyDtos;
import com.divinecorner.service.LoyaltyService;
import com.divinecorner.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.UUID;

@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;
    private final LoyaltyService loyaltyService;

    @GetMapping("/profile")
    public ResponseEntity<UserResponse> getProfile(Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(userService.getProfile(userId));
    }

    /** The logged-in customer's TDC loyalty points (matched by the mobile number on their profile). */
    @GetMapping("/loyalty")
    public ResponseEntity<LoyaltyDtos.MyLoyaltyResponse> myLoyalty(Authentication authentication) {
        return ResponseEntity.ok(loyaltyService.myLoyalty((UUID) authentication.getPrincipal()));
    }

    @PutMapping("/profile")
    public ResponseEntity<UserResponse> updateProfile(
            @Valid @RequestBody UpdateProfileRequest request,
            Authentication authentication) {
        UUID userId = (UUID) authentication.getPrincipal();
        return ResponseEntity.ok(userService.updateProfile(userId, request));
    }
}