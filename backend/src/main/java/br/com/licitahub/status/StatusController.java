package br.com.licitahub.status;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Profile("(dev | test) & !prod")
@RestController
public class StatusController {

    @GetMapping("/api/v1/status")
    public StatusResponse getStatus() {
        return new StatusResponse("ok");
    }
}
