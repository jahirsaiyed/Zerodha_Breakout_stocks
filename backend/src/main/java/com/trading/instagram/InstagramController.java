package com.trading.instagram;

import com.trading.common.ApiResponse;
import com.trading.instagram.dto.AddToSignalsRequest;
import com.trading.instagram.dto.AddToSignalsResult;
import com.trading.instagram.dto.DeleteTradesRequest;
import com.trading.instagram.dto.DeleteTradesResult;
import com.trading.instagram.dto.ImportResult;
import com.trading.instagram.dto.InstagramExportFile;
import com.trading.instagram.dto.InstagramQuote;
import com.trading.instagram.dto.InstagramTradeResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Instagram trade setups imported from a Breakout Desk export, and promotion of them to signals. */
@RestController
@RequestMapping("/api/instagram")
@RequiredArgsConstructor
public class InstagramController {

    private final InstagramTradeService instagramTradeService;

    @GetMapping("/trades")
    public ResponseEntity<ApiResponse<List<InstagramTradeResponse>>> list() {
        return ResponseEntity.ok(ApiResponse.success(instagramTradeService.list()));
    }

    @GetMapping("/quotes")
    public ResponseEntity<ApiResponse<List<InstagramQuote>>> quotes() {
        return ResponseEntity.ok(ApiResponse.success(instagramTradeService.quotes()));
    }

    @PostMapping("/import")
    public ResponseEntity<ApiResponse<ImportResult>> importExport(@Valid @RequestBody InstagramExportFile file) {
        return ResponseEntity.ok(ApiResponse.success(instagramTradeService.importExport(file)));
    }

    /** Bulk delete; a POST because a DELETE body is dropped by some proxies. */
    @PostMapping("/trades/delete")
    public ResponseEntity<ApiResponse<DeleteTradesResult>> deleteTrades(@Valid @RequestBody DeleteTradesRequest req) {
        return ResponseEntity.ok(ApiResponse.success(instagramTradeService.deleteTrades(req.ids())));
    }

    @PostMapping("/trades/add-to-signals")
    public ResponseEntity<ApiResponse<AddToSignalsResult>> addToSignals(@Valid @RequestBody AddToSignalsRequest req) {
        return ResponseEntity.ok(ApiResponse.success(instagramTradeService.addToSignals(req.ids())));
    }
}
