package com.udaan.profile.controller;

import com.udaan.common.ApiResponse;
import com.udaan.profile.entity.User;
import com.udaan.profile.repository.UserRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Optional;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final UserRepository userRepository;

    public AuthController(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    public static class RegisterRequest {
        private String name;
        private String email;
        private String password;
        private String targetRole;
        private String education;
        private String experienceSummary;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
        public String getTargetRole() { return targetRole; }
        public void setTargetRole(String targetRole) { this.targetRole = targetRole; }
        public String getEducation() { return education; }
        public void setEducation(String education) { this.education = education; }
        public String getExperienceSummary() { return experienceSummary; }
        public void setExperienceSummary(String experienceSummary) { this.experienceSummary = experienceSummary; }
    }

    public static class LoginRequest {
        private String email;
        private String password;

        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
    }

    @PostMapping("/register")
    @Transactional
    public ResponseEntity<ApiResponse<User>> register(@RequestBody RegisterRequest request) {
        if (request.getEmail() == null || request.getEmail().trim().isEmpty()) {
            throw new IllegalArgumentException("Email is required");
        }
        if (request.getName() == null || request.getName().trim().isEmpty()) {
            throw new IllegalArgumentException("Name is required");
        }
        if (request.getTargetRole() == null || request.getTargetRole().trim().isEmpty()) {
            throw new IllegalArgumentException("Target profession or role is required");
        }

        String role = request.getTargetRole().trim();

        Optional<User> existing = userRepository.findByEmail(request.getEmail().trim().toLowerCase());
        if (existing.isPresent()) {
            User existingUser = existing.get();
            existingUser.setName(request.getName().trim());
            existingUser.setTargetRole(role);
            if (request.getEducation() != null && !request.getEducation().isBlank()) {
                existingUser.setEducation(request.getEducation().trim());
            }
            if (request.getExperienceSummary() != null && !request.getExperienceSummary().isBlank()) {
                existingUser.setExperienceSummary(request.getExperienceSummary().trim());
            }
            userRepository.save(existingUser);
            return ResponseEntity.ok(ApiResponse.ok("User session restored", existingUser));
        }

        User user = new User();
        user.setName(request.getName().trim());
        user.setEmail(request.getEmail().trim().toLowerCase());
        user.setTargetRole(role);
        user.setPasswordHash(request.getPassword() != null ? request.getPassword() : "default123");
        if (request.getEducation() != null && !request.getEducation().isBlank()) {
            user.setEducation(request.getEducation().trim());
        }
        if (request.getExperienceSummary() != null && !request.getExperienceSummary().isBlank()) {
            user.setExperienceSummary(request.getExperienceSummary().trim());
        }
        user = userRepository.save(user);

        return ResponseEntity.ok(ApiResponse.ok("User registered successfully", user));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<User>> login(@RequestBody LoginRequest request) {
        if (request.getEmail() == null || request.getEmail().trim().isEmpty()) {
            throw new IllegalArgumentException("Email is required");
        }

        User user = userRepository.findByEmail(request.getEmail().trim().toLowerCase())
                .orElseThrow(() -> new IllegalArgumentException("No account registered with email: " + request.getEmail()));

        return ResponseEntity.ok(ApiResponse.ok("Login successful", user));
    }

    @GetMapping("/users")
    public ResponseEntity<ApiResponse<List<User>>> getAllUsers() {
        return ResponseEntity.ok(ApiResponse.ok(userRepository.findAll()));
    }
}
