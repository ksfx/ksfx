package ch.ksfx.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * The pages that need no controller logic: /home and login. They used to be plain view
 * controllers (MvcConfig.addViewControllers), but those bypass every @ControllerAdvice - so the
 * instance banner on the login page showed "UNKNOWN" instead of the instance's name. As handler
 * methods they get the global model attributes like every other page.
 *
 * NOT "/": that is HomeController.index (homepage content, display-mode cookie -> session). A
 * GET mapping here would win over its method-less mapping and silently replace it.
 */
@Controller
public class PublicPagesController
{
    @GetMapping("/home")
    public String home()
    {
        return "home";
    }

    @GetMapping("/login")
    public String login()
    {
        return "login";
    }
}
