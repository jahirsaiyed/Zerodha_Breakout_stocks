package com.trading.portfolio.ignored;

import com.trading.common.ApiResponse;
import com.trading.portfolio.PortfolioDbService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** The signed-in user's ignored holdings (no unmanaged-holding alerts for these symbols). */
@RestController
@RequestMapping("/api/users/me/ignored-holdings")
@RequiredArgsConstructor
public class IgnoredHoldingController {

    private final IgnoredHoldingService service;
    private final PortfolioDbService portfolioDbService;

    public record IgnoreRequest(String symbol) {}

    @GetMapping
    public ResponseEntity<ApiResponse<List<String>>> list(Authentication auth) {
        return ResponseEntity.ok(ApiResponse.success(service.list(userId(auth))));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<List<String>>> add(@RequestBody IgnoreRequest req, Authentication auth) {
        Long userId = userId(auth);
        service.ignore(userId, req == null ? null : req.symbol());
        return ResponseEntity.ok(ApiResponse.success(service.list(userId)));
    }

    @DeleteMapping("/{symbol}")
    public ResponseEntity<ApiResponse<List<String>>> remove(@PathVariable String symbol, Authentication auth) {
        Long userId = userId(auth);
        service.unignore(userId, symbol);
        return ResponseEntity.ok(ApiResponse.success(service.list(userId)));
    }

    private Long userId(Authentication auth) {
        return portfolioDbService.getUserIdByEmail(auth.getName());
    }
}
