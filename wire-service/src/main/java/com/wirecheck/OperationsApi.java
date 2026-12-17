package com.wirecheck;

import io.swagger.v3.oas.annotations.Operation;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Read-only facts about a running release, for post-application checks. */
@RestController
@RequestMapping(value = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
class OperationsApi {
    private final WireStore store;
    private final SettlementJob settlements;

    OperationsApi(WireStore store, SettlementJob settlements) {
        this.store = store;
        this.settlements = settlements;
    }

    @GetMapping("/reference-data")
    @Operation(summary = "Show the applied database version and the seeded reference data")
    ReferenceData referenceData() {
        return new ReferenceData(store.schemaVersion(), store.accounts().stream()
                .map(account -> new ReferenceAccount(account.id(), account.holderName(), account.currency(), account.status())).toList(),
                store.holidays(), store.watchlistEntries());
    }

    @GetMapping("/settlement-files")
    @Operation(summary = "List the settlement files, newest first")
    List<SettlementJob.FileEntry> settlementFiles() throws IOException {
        return settlements.files();
    }

    public record ReferenceData(String schemaVersion, List<ReferenceAccount> accounts, List<LocalDate> holidays, int watchlistEntries) {}
    public record ReferenceAccount(UUID id, String holderName, String currency, String status) {}
}
