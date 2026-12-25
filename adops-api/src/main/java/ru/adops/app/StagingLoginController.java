package ru.adops.app;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;
import jakarta.servlet.http.HttpServletResponse;

@RestController
@Profile("staging")
class StagingLoginController {
    @GetMapping("/login") void login(HttpServletResponse response){
        response.setStatus(302);response.setHeader("Location","/oauth2/authorization/adops");
    }
}
