package com.killerprotocol.gateway.error;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class FallbackController {

    @RequestMapping("/fallback")
    public void fallback() {
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
    }
}