package ch.ksfx.controller.admin;

import ch.ksfx.dao.AgenticAccessDAO;
import ch.ksfx.services.ServerTexts;
import ch.ksfx.services.agentic.AiBillingService;
import ch.ksfx.services.agentic.AiUsageService;
import ch.ksfx.services.project.UserScope;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;

/**
 * Platform > KSFX AI: the accesses KSFX itself provides, which accounts may use them with what
 * monthly quota (entitling and topping up is the administrator's manual act for now), and KSFX's
 * price list. See AiBillingService. /admin/** is ADMIN-only (WebSecurityConfig).
 */
@Controller
public class AiBillingController
{
    private final AiBillingService aiBillingService;
    private final AgenticAccessDAO agenticAccessDAO;
    private final UserScope userScope;
    private final ServerTexts serverTexts;

    public AiBillingController(AiBillingService aiBillingService, AgenticAccessDAO agenticAccessDAO, UserScope userScope, ServerTexts serverTexts)
    {
        this.aiBillingService = aiBillingService;
        this.agenticAccessDAO = agenticAccessDAO;
        this.userScope = userScope;
        this.serverTexts = serverTexts;
    }

    @GetMapping({"/admin/ai", "/admin/ai/"})
    public String index(Model model)
    {
        model.addAttribute("month", AiUsageService.currentMonth());
        model.addAttribute("ksfxAccesses", agenticAccessDAO.getKsfxAccesses());
        model.addAttribute("budgets", aiBillingService.overview());
        model.addAttribute("prices", aiBillingService.prices());

        return "admin/ai/ai";
    }

    @PostMapping("/admin/ai/account")
    public String saveAccount(@RequestParam("userId") Long userId,
                              @RequestParam(value = "entitled", defaultValue = "false") boolean entitled,
                              @RequestParam(value = "monthlyQuota", required = false) BigDecimal monthlyQuota,
                              RedirectAttributes redirectAttributes)
    {
        aiBillingService.saveAccount(userId, entitled, monthlyQuota);
        redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Saved."));

        return "redirect:/admin/ai#accounts";
    }

    @PostMapping("/admin/ai/topup")
    public String topUp(@RequestParam("userId") Long userId, @RequestParam(value = "units", required = false) BigDecimal units, RedirectAttributes redirectAttributes)
    {
        if (units == null || units.signum() <= 0) {
            redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Please enter how many units to add."));
            redirectAttributes.addFlashAttribute("resultError", true);
        } else {
            aiBillingService.topUp(userId, units, userScope.currentUser().getUsername());
            redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Topped up."));
        }

        return "redirect:/admin/ai#accounts";
    }

    @PostMapping("/admin/ai/price")
    public String savePrice(@RequestParam(value = "id", required = false) Long id,
                            @RequestParam(value = "provider", required = false) String provider,
                            @RequestParam(value = "modelPrefix", required = false) String modelPrefix,
                            @RequestParam(value = "input", required = false) BigDecimal input,
                            @RequestParam(value = "output", required = false) BigDecimal output,
                            @RequestParam(value = "cacheWrite", required = false) BigDecimal cacheWrite,
                            @RequestParam(value = "cacheRead", required = false) BigDecimal cacheRead,
                            RedirectAttributes redirectAttributes)
    {
        aiBillingService.savePrice(id, provider, modelPrefix, input, output, cacheWrite, cacheRead);
        redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Saved."));

        return "redirect:/admin/ai#prices";
    }

    @PostMapping("/admin/ai/price/delete")
    public String deletePrice(@RequestParam("id") Long id, RedirectAttributes redirectAttributes)
    {
        aiBillingService.deletePrice(id);
        redirectAttributes.addFlashAttribute("resultMessage", serverTexts.tr("Deleted."));

        return "redirect:/admin/ai#prices";
    }
}
