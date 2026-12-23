//https://github.com/neocorp/spring-mvc-thymeleaf-crud/tree/master/src/main/resources/templates
package ch.ksfx.controller;

import ch.ksfx.dao.GenericDataStoreDAO;
import ch.ksfx.model.GenericDataStore;
import ch.ksfx.services.DisplayModeInterceptor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.RequestMapping;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Controller
public class HomeController
{
    public static final String HOMEPAGE_CONTENT_KEY = "LOGIN_PAGE_INFORMATION";

    private GenericDataStoreDAO genericDataStoreDAO;

    public HomeController(GenericDataStoreDAO genericDataStoreDAO)
    {
        this.genericDataStoreDAO = genericDataStoreDAO;
    }

    @RequestMapping("/")
    public String index(Model model)
    {
        GenericDataStore genericDataStore = genericDataStoreDAO.getGenericDataStoreForKey(HomeController.HOMEPAGE_CONTENT_KEY);

        if (genericDataStore == null) {
            genericDataStore = new GenericDataStore(HomeController.HOMEPAGE_CONTENT_KEY, "");
        }

        model.addAttribute("homepageContent", genericDataStore.getDataValue());

        return "home";
    }

    /**
     * Flips the mode the user currently sees and goes back to the page the switch was clicked on.
     * Only the path of the Referer is used, so this can never redirect to another host.
     */
    @RequestMapping("/toggledisplaymode")
    public String toggleDisplayMode(HttpServletRequest request, HttpServletResponse response)
    {
        String mode = DisplayModeInterceptor.DARK.equals(DisplayModeInterceptor.cookieMode(request))
                ? DisplayModeInterceptor.BRIGHT : DisplayModeInterceptor.DARK;

        DisplayModeInterceptor.writeCookie(response, mode);
        request.getSession().setAttribute(DisplayModeInterceptor.NAME, mode);

        return "redirect:" + backTarget(request);
    }

    /** Switches between the simple UI (left sidebar, start page) and the classic one. */
    @RequestMapping("/toggleuilevel")
    public String toggleUiLevel(HttpServletRequest request, HttpServletResponse response)
    {
        boolean simple = !DisplayModeInterceptor.isSimple(request);
        DisplayModeInterceptor.writeUiLevelCookie(response, simple);

        return simple ? "redirect:/start" : "redirect:/dashboard/";
    }

    /** Sets the UI language (cookie, see UiLocaleResolver) and goes back to the page it was picked on. */
    @RequestMapping("/setlanguage/{language}")
    public String setLanguage(@org.springframework.web.bind.annotation.PathVariable String language, HttpServletRequest request, HttpServletResponse response)
    {
        new ch.ksfx.services.UiLocaleResolver().setLocale(request, response, java.util.Locale.forLanguageTag(language));

        return "redirect:" + backTarget(request);
    }

    private String backTarget(HttpServletRequest request)
    {
        String referer = request.getHeader("Referer");

        if (referer == null) {
            return "/";
        }

        try {
            java.net.URI uri = new java.net.URI(referer);
            String path = uri.getRawPath();

            if (path == null || !path.startsWith("/") || path.startsWith("//") || path.startsWith("/toggledisplaymode") || path.startsWith("/setlanguage")) {
                return "/";
            }

            return uri.getRawQuery() == null ? path : path + "?" + uri.getRawQuery();
        } catch (java.net.URISyntaxException e) {
            return "/";
        }
    }
}
