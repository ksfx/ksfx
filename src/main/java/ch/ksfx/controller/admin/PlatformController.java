package ch.ksfx.controller.admin;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * "Platform" (UX redesign): the one place for whoever runs the KSFX installation - accounts,
 * workspaces, AI setup, mail, logs. It replaces the long Admin menu of the classic top bar on the
 * simple level and only links to the existing admin pages. /admin/** is ADMIN-only
 * (WebSecurityConfig), so this page is too.
 */
@Controller
public class PlatformController
{
    @GetMapping({"/admin/platform", "/admin/platform/"})
    public String index()
    {
        return "admin/platform";
    }
}
