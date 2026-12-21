package vn.iotstar.controller;

import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import vn.iotstar.entity.SupportUser;

@Controller
public class PageController {

    @GetMapping({"/", "/support"})
    public String supportPage() {
        return "support";
    }

    @GetMapping("/login")
    public String loginPage() {
        return "login";
    }

    @GetMapping("/agent")
    public String agentPage(Authentication authentication, Model model) {
        if (authentication != null && authentication.getPrincipal() instanceof SupportUser user) {
            model.addAttribute("currentAgent", user);
        }
        return "agent";
    }
}
