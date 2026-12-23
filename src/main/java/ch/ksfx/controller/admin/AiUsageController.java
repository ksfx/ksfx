package ch.ksfx.controller.admin;

import ch.ksfx.services.agentic.AiUsageService;
import io.ebean.SqlRow;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;

/**
 * Platform > Usage: what the AI teammates of all workspaces consumed in a month, read from the
 * usage journal (AiUsageService). /admin/** is ADMIN-only (WebSecurityConfig).
 */
@Controller
public class AiUsageController
{
    private static final String[] EXPORT_COLUMNS = {"created_at", "billing_user_name", "project_id", "project_name", "agent_id", "agent_name", "access_id", "access_name",
            "ksfx_access", "provider", "model", "input_tokens", "output_tokens", "cache_creation_tokens", "cache_read_tokens", "duration_ms", "units", "failed"};

    private final AiUsageService aiUsageService;

    public AiUsageController(AiUsageService aiUsageService)
    {
        this.aiUsageService = aiUsageService;
    }

    @GetMapping({"/admin/usage", "/admin/usage/"})
    public String index(@RequestParam(value = "month", required = false) String requestedMonth, Model model)
    {
        String month = AiUsageService.monthOrCurrent(requestedMonth);

        model.addAttribute("month", month);
        model.addAttribute("months", aiUsageService.months());
        model.addAttribute("total", aiUsageService.total(month));
        model.addAttribute("byAccount", aiUsageService.byAccount(month));
        model.addAttribute("byProject", aiUsageService.byProject(month));
        model.addAttribute("byModel", aiUsageService.byModel(month));

        return "admin/usage/usage";
    }

    @GetMapping("/admin/usage/export")
    public ResponseEntity<byte[]> export(@RequestParam(value = "month", required = false) String requestedMonth)
    {
        String month = AiUsageService.monthOrCurrent(requestedMonth);
        SimpleDateFormat timestamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        StringBuilder csv = new StringBuilder("﻿").append(String.join(";", EXPORT_COLUMNS)).append("\r\n");

        for (SqlRow row : aiUsageService.rows(month)) {
            for (int i = 0; i < EXPORT_COLUMNS.length; i++) {
                Object value = row.get(EXPORT_COLUMNS[i]);
                String text = value == null ? "" : value instanceof java.util.Date ? timestamp.format((java.util.Date) value) : String.valueOf(value);

                // Names are free text: quote them, and keep a spreadsheet from reading one as a formula.
                if (!text.isEmpty() && "=+-@".indexOf(text.charAt(0)) >= 0 && !(value instanceof Number)) {
                    text = "'" + text;
                }

                csv.append(i == 0 ? "" : ";").append('"').append(text.replace("\"", "\"\"")).append('"');
            }

            csv.append("\r\n");
        }

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"ksfx-usage-" + month + ".csv\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.toString().getBytes(StandardCharsets.UTF_8));
    }
}
