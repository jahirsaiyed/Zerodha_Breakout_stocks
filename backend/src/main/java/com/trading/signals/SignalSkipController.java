package com.trading.signals;

import com.trading.common.ApiResponse;
import com.trading.portfolio.PortfolioDbService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Set;

/** The signed-in user's "don't auto-trade" choices. Signals are shared; skips are per user. */
@RestController
@RequestMapping("/api/signals")
@RequiredArgsConstructor
public class SignalSkipController {

    private final SignalSkipService skipService;
    private final PortfolioDbService portfolioDbService;

    @GetMapping("/skips")
    public ResponseEntity<ApiResponse<Set<Long>>> skipped(Authentication auth) {
        return ResponseEntity.ok(ApiResponse.success(skipService.skippedSignalIds(userId(auth))));
    }

    @PostMapping("/{id}/skip")
    public ResponseEntity<ApiResponse<Void>> skip(@PathVariable Long id, Authentication auth) {
        skipService.skip(userId(auth), id);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    @DeleteMapping("/{id}/skip")
    public ResponseEntity<ApiResponse<Void>> unskip(@PathVariable Long id, Authentication auth) {
        skipService.unskip(userId(auth), id);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    private Long userId(Authentication auth) {
        return portfolioDbService.getUserIdByEmail(auth.getName());
    }
}
