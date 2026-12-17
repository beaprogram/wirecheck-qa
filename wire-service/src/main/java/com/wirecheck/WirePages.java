package com.wirecheck;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
class WirePages {
    private final WireService wires;

    WirePages(WireService wires) {
        this.wires = wires;
    }

    @ModelAttribute
    void currentUser(Authentication auth, Model model) {
        if (auth == null) {
            return;
        }
        model.addAttribute("username", auth.getName());
        model.addAttribute("maker", hasRole(auth, "MAKER"));
        model.addAttribute("checker", hasRole(auth, "CHECKER"));
        model.addAttribute("compliance", hasRole(auth, "COMPLIANCE"));
    }

    private static boolean hasRole(Authentication auth, String role) {
        return auth.getAuthorities().stream().anyMatch(value -> value.getAuthority().equals("ROLE_" + role));
    }

    @GetMapping("/")
    String home() {
        return "redirect:/wires";
    }

    @GetMapping("/login")
    String login() {
        return "login";
    }

    @GetMapping("/wires")
    String list(@RequestParam(required = false) WireStatus status, @RequestParam(defaultValue = "0") int page, Model model) {
        return renderList(status, page, "/wires", "Wires", false, model);
    }

    @GetMapping("/wires/approval-queue")
    String approvals(@RequestParam(defaultValue = "0") int page, Model model) {
        return renderList(WireStatus.PENDING_APPROVAL, page, "/wires/approval-queue", "Approval queue", true, model);
    }

    @GetMapping("/wires/compliance-queue")
    String holds(@RequestParam(defaultValue = "0") int page, Model model) {
        return renderList(WireStatus.ON_HOLD, page, "/wires/compliance-queue", "Compliance hold queue", true, model);
    }

    private String renderList(WireStatus status, int page, String path, String heading, boolean queue, Model model) {
        var result = wires.page(status, page);
        model.addAttribute("rows", result.items().stream().map(WireView::from).toList());
        model.addAttribute("page", result.page());
        model.addAttribute("hasNext", result.hasNext());
        model.addAttribute("status", status);
        model.addAttribute("statuses", WireStatus.values());
        model.addAttribute("listPath", path);
        model.addAttribute("heading", heading);
        model.addAttribute("queue", queue);
        return "wires";
    }

    @GetMapping("/wires/new")
    String form(@RequestParam(defaultValue = "domestic") String route, Model model) {
        populateForm(model, route, Map.of(), UUID.randomUUID().toString());
        return "new-wire";
    }

    @PostMapping("/wires")
    ModelAndView create(@RequestParam Map<String, String> fields, Authentication actor, Model model) {
        String route = fields.getOrDefault("route", "domestic");
        try {
            boolean international = route.equals("international");
            if (international && fields.getOrDefault("creditorBic", "").isBlank()) {
                throw WireProblem.invalid("INVALID_BIC", "creditorBic", "Enter a BIC with eight or eleven characters.");
            }
            WireRequest request = new WireRequest(accountId(fields.get("debtorAccountId")), fields.get("creditorName"),
                    international ? null : fields.get("creditorInstitution"), international ? null : fields.get("creditorTransit"),
                    fields.get("creditorAccount"), international ? fields.get("creditorBic") : null,
                    international ? fields.get("creditorIban") : null, amount(fields.get("amount")),
                    fields.get("currency"), fields.get("purpose"));
            var created = wires.create(fields.get("idempotencyKey"), request, actor.getName());
            return new ModelAndView("redirect:/wires/" + created.wire().id());
        } catch (WireProblem problem) {
            populateForm(model, route, fields, fields.get("idempotencyKey"));
            model.addAttribute("error", problem.getMessage());
            model.addAttribute("errorField", problem.field());
            return new ModelAndView("new-wire", model.asMap(), problem.status());
        }
    }

    @GetMapping("/wires/{id}")
    String detail(@PathVariable UUID id, Model model) {
        Wire wire = wires.get(id);
        model.addAttribute("wire", WireView.from(wire));
        model.addAttribute("audit", wires.events(id));
        model.addAttribute("message", wire.pacs008());
        return "wire";
    }

    @PostMapping("/wires/{id}/{action:approve|reject|release|confirm-duplicate|compliance-decision}")
    String action(@PathVariable UUID id, @PathVariable String action, @RequestParam(required = false) String reason,
                  @RequestParam(required = false) Boolean clear, Authentication actor, RedirectAttributes redirect) {
        try {
            switch (action) {
                case "approve" -> wires.approve(id, actor.getName());
                case "reject" -> wires.reject(id, actor.getName(), reason);
                case "release" -> wires.release(id, actor.getName());
                case "confirm-duplicate" -> wires.confirmDuplicate(id, actor.getName());
                case "compliance-decision" -> {
                    if (clear == null) {
                        throw WireProblem.invalid("REQUIRED_FIELD", "clear", "Choose a screening decision.");
                    }
                    wires.complianceDecision(id, actor.getName(), clear, reason);
                }
                default -> throw new IllegalArgumentException("Unknown action.");
            }
        } catch (WireProblem problem) {
            redirect.addFlashAttribute("error", problem.getMessage());
        }
        return "redirect:/wires/" + id;
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(WireProblem.class)
    ModelAndView pageError(WireProblem problem) {
        return new ModelAndView("wire-error", Map.of("error", problem.getMessage()), problem.status());
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ModelAndView parameterError() {
        return PageErrors.page(HttpStatus.BAD_REQUEST);
    }

    @org.springframework.web.bind.annotation.ExceptionHandler(DataIntegrityViolationException.class)
    ModelAndView constraintError(DataIntegrityViolationException exception) {
        return pageError(WireProblem.constraint(exception));
    }

    private void populateForm(Model model, String route, Map<String, String> fields, String key) {
        model.addAttribute("international", "international".equals(route));
        model.addAttribute("accounts", wires.accounts());
        model.addAttribute("fields", fields);
        model.addAttribute("key", key == null || key.isBlank() ? UUID.randomUUID().toString() : key);
    }

    private static UUID accountId(String value) {
        try {
            return UUID.fromString(value == null ? "" : value);
        } catch (IllegalArgumentException exception) {
            throw WireProblem.invalid("REQUIRED_FIELD", "debtorAccountId", "Choose a debtor account.");
        }
    }

    /** Plain ASCII digits only. BigDecimal alone would also accept exponents, signs, and digits from other scripts. */
    private static BigDecimal amount(String value) {
        String amount = value == null ? "" : value.strip();
        if (!amount.matches("[0-9]{1,15}(\\.[0-9]{1,15})?")) {
            throw WireProblem.invalid("INVALID_AMOUNT", "amount", "Enter the amount in digits, such as 1250.00.");
        }
        return new BigDecimal(amount);
    }
}
