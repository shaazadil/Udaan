package com.udaan.doubts.controller;

import com.udaan.common.ApiResponse;
import com.udaan.doubts.dto.DoubtDtos.*;
import com.udaan.doubts.service.DoubtService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/doubts")
public class DoubtController {

    private final DoubtService doubtService;

    public DoubtController(DoubtService doubtService) {
        this.doubtService = doubtService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<DoubtSessionDto>>> getUserSessions(
            @RequestParam(value = "userId", defaultValue = "1") Long userId) {
        return ResponseEntity.ok(ApiResponse.ok(doubtService.getUserSessions(userId)));
    }

    @GetMapping("/{sessionId}")
    public ResponseEntity<ApiResponse<DoubtSessionDto>> getSession(@PathVariable Long sessionId) {
        return ResponseEntity.ok(ApiResponse.ok(doubtService.getSessionById(sessionId)));
    }

    @PostMapping("/ask")
    public ResponseEntity<ApiResponse<DoubtReplyResponse>> askDoubt(
            @RequestParam(value = "userId", defaultValue = "1") Long userId,
            @RequestBody AskDoubtRequest request) {
        return ResponseEntity.ok(ApiResponse.ok("Doubt resolved", doubtService.askDoubt(userId, request)));
    }

    @DeleteMapping("/{sessionId}")
    public ResponseEntity<ApiResponse<Void>> deleteSession(@PathVariable Long sessionId) {
        doubtService.deleteSession(sessionId);
        return ResponseEntity.ok(ApiResponse.ok("Doubt thread deleted", null));
    }
}
