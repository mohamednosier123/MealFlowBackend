package com.app.shared.web;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The sentences a refusal can be read in, for a client that would rather be told than hard-code them.
 *
 * <p>Open on purpose: the sign-in screen has to explain a wrong password before there is a session to read anything
 * else with.
 */
@RestController
@RequestMapping("/api/v1/i18n")
class I18nController {

    record Catalogue(String language, Map<String, String> messages) {}

    @GetMapping("/messages")
    Catalogue messages(@RequestParam(required = false, defaultValue = "ar") String lang) {
        String language = "en".equalsIgnoreCase(lang) ? "en" : "ar";
        return new Catalogue(language, RefusalMessages.all(language));
    }
}
