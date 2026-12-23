package ch.ksfx.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;

/**
 * Texts for the page scripts in the user's language: every "js." key of messages*.properties as
 * window.ksfxTexts = {"English sentence": "translated sentence"}; scripts call T('English
 * sentence') and get the sentence back unchanged when there is no entry. Keeps the scripts readable
 * and the translations in the same files as the template texts.
 */
@Controller
public class UiTextsController
{
    @GetMapping(value = "/uitexts.js", produces = "application/javascript;charset=UTF-8")
    public ResponseEntity<String> texts(Locale locale) throws Exception
    {
        ResourceBundle english = ResourceBundle.getBundle("messages", Locale.ROOT);
        ResourceBundle current = ResourceBundle.getBundle("messages", locale, ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
        Map<String, String> texts = new LinkedHashMap<>();

        for (String key : english.keySet()) {
            if (key.startsWith("js.") && current.containsKey(key)) {
                texts.put(english.getString(key), current.getString(key));
            }
        }

        String script = "window.ksfxTexts = " + new ObjectMapper().writeValueAsString(texts).replace("</", "<\\/") + ";\n"
                + "window.T = function (s) { return (window.ksfxTexts && window.ksfxTexts[s]) || s; };\n";

        return ResponseEntity.ok().cacheControl(CacheControl.noCache()).contentType(MediaType.parseMediaType("application/javascript;charset=UTF-8")).body(script);
    }
}
