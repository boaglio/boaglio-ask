package com.boaglio.ask.web;

import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import com.boaglio.ask.config.AskProperties;
import com.boaglio.ask.database.BlogDatabase;
import com.boaglio.ask.service.AskService;

import jakarta.servlet.http.HttpServletRequest;

@Controller
public class AskController {

    private static final List<String> EXAMPLES = List.of("example.1", "example.2", "example.3", "example.4", "example.5");

    private final AskService service;
    private final BlogDatabase database;
    private final AskProperties props;

    public AskController(AskService service, BlogDatabase database, AskProperties props) {
        this.service = service;
        this.database = database;
        this.props = props;
    }

    @GetMapping({"/", "/en/"})
    public String page(Locale locale, Model model) {
        return render(locale, model);
    }

    @GetMapping("/en")
    public String english() {
        return "redirect:/en/";
    }

    /** POST, so that crawlers and link previews don't ask (and spend) anything. */
    @PostMapping({"/", "/en/"})
    public String ask(@RequestParam(defaultValue = "") String question, Locale locale, HttpServletRequest request, Model model) {
        model.addAttribute("question", question);
        model.addAttribute("reply", service.ask(question, locale, request.getRemoteAddr()));
        return render(locale, model);
    }

    private String render(Locale locale, Model model) {
        boolean english = locale.getLanguage().equals("en");
        model.addAttribute("english", english);
        model.addAttribute("action", english ? "/en/" : "/");
        model.addAttribute("blogUrl", props.blogUrl());
        model.addAttribute("maxQuestion", AskService.MAX_QUESTION);
        model.addAttribute("posts", database.countPosts());
        model.addAttribute("examples", EXAMPLES);
        return "index";
    }
}
