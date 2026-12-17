package com.wirecheck;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import jakarta.servlet.http.HttpServletRequest;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.util.List;
import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(value = "/api/v1", produces = MediaType.APPLICATION_JSON_VALUE)
@SecurityScheme(name = "demoToken", type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT",
        description = "Request a token from POST /api/auth/token. It is valid for 15 minutes.")
@SecurityScheme(name = "demoBasic", type = SecuritySchemeType.HTTP, scheme = "basic",
        description = "Deprecated. Use an access token. Basic authentication checks the password hash on every request and will be removed.")
@SecurityRequirement(name = "demoToken")
@SecurityRequirement(name = "demoBasic")
public class WireApi {
    private final WireService wires;

    WireApi(WireService wires) {
        this.wires = wires;
    }

    @PostMapping(value = "/wires", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Submit a wire using an idempotency key")
    ResponseEntity<WireView> create(@RequestHeader(name = "Idempotency-Key", required = false) String key,
                                    @RequestBody WireRequest request, Principal actor) {
        var result = wires.create(key, request, actor.getName());
        WireView view = WireView.from(result.wire());
        return result.replayed() ? ResponseEntity.ok(view)
                : ResponseEntity.created(URI.create("/api/v1/wires/" + view.id())).body(view);
    }

    @GetMapping("/wires/{id}")
    WireView one(@PathVariable UUID id) {
        return WireView.from(wires.get(id));
    }

    @GetMapping("/wires")
    Page list(@RequestParam(required = false) WireStatus status, @RequestParam(defaultValue = "0") int page) {
        var result = wires.page(status, page);
        return new Page(result.items().stream().map(WireView::from).toList(), result.page(), WireStore.PAGE_SIZE, result.hasNext());
    }

    @PostMapping("/wires/{id}/approve")
    WireView approve(@PathVariable UUID id, Principal actor) {
        return WireView.from(wires.approve(id, actor.getName()));
    }

    @PostMapping("/wires/{id}/reject")
    WireView reject(@PathVariable UUID id, @RequestBody(required = false) Reason reason, Principal actor) {
        return WireView.from(wires.reject(id, actor.getName(), reason == null ? null : reason.reason()));
    }

    @PostMapping("/wires/{id}/release")
    WireView release(@PathVariable UUID id, Principal actor) {
        return WireView.from(wires.release(id, actor.getName()));
    }

    @PostMapping("/wires/{id}/confirm-duplicate")
    WireView confirmDuplicate(@PathVariable UUID id, Principal actor) {
        return WireView.from(wires.confirmDuplicate(id, actor.getName()));
    }

    @PostMapping(value = "/wires/{id}/compliance-decision", consumes = MediaType.APPLICATION_JSON_VALUE)
    WireView complianceDecision(@PathVariable UUID id, @RequestBody ComplianceDecision decision, Principal actor) {
        if (decision.clear() == null) {
            throw WireProblem.invalid("REQUIRED_FIELD", "clear", "Choose whether to clear the screening hold.");
        }
        return WireView.from(wires.complianceDecision(id, actor.getName(), decision.clear(), decision.reason()));
    }

    @PostMapping(value = "/iso/pacs002", consumes = {MediaType.APPLICATION_XML_VALUE, MediaType.TEXT_XML_VALUE})
    @Operation(summary = "Record a settlement or rejection from a teaching status report",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @io.swagger.v3.oas.annotations.media.Content(mediaType = MediaType.APPLICATION_XML_VALUE,
                            schema = @io.swagger.v3.oas.annotations.media.Schema(type = "string"))))
    WireView statusReport(HttpServletRequest request, Principal actor) throws IOException {
        return WireView.from(wires.applyStatusReport(xml(request), actor.getName()));
    }

    @PostMapping(value = "/iso/pacs004", consumes = {MediaType.APPLICATION_XML_VALUE, MediaType.TEXT_XML_VALUE})
    @Operation(summary = "Record a full return from a teaching return message",
            requestBody = @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @io.swagger.v3.oas.annotations.media.Content(mediaType = MediaType.APPLICATION_XML_VALUE,
                            schema = @io.swagger.v3.oas.annotations.media.Schema(type = "string"))))
    WireView paymentReturn(HttpServletRequest request, Principal actor) throws IOException {
        return WireView.from(wires.applyReturn(xml(request), actor.getName()));
    }

    @GetMapping(value = "/wires/{id}/pacs008", produces = MediaType.APPLICATION_XML_VALUE)
    String creditTransfer(@PathVariable UUID id) {
        return wires.creditTransfer(id);
    }

    @GetMapping("/wires/{id}/events")
    List<WireEvent> events(@PathVariable UUID id) {
        return wires.events(id);
    }

    @GetMapping("/accounts/{id}")
    Account account(@PathVariable UUID id) {
        return wires.account(id);
    }

    private static String xml(HttpServletRequest request) throws IOException {
        byte[] bytes = request.getInputStream().readNBytes(WireXml.MAX_BYTES + 1);
        if (bytes.length > WireXml.MAX_BYTES) {
            throw WireProblem.invalid("XML_TOO_LARGE", null, "The XML body exceeds the size limit.");
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        } catch (java.nio.charset.CharacterCodingException exception) {
            throw WireProblem.invalid("INVALID_XML", null, "The XML body must be UTF-8.");
        }
    }

    public record Page(List<WireView> items, int page, int size, boolean hasNext) {}
    public record Reason(String reason) {}
    public record ComplianceDecision(Boolean clear, String reason) {}
}
