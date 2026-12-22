package com.iretail.experimentation.admin.web;

import com.iretail.experimentation.admin.api.CreateExperimentRequest;
import com.iretail.experimentation.admin.api.EnabledRequest;
import com.iretail.experimentation.admin.api.ExperimentAdminException;
import com.iretail.experimentation.admin.api.ExperimentDto;
import com.iretail.experimentation.admin.api.VariantDto;
import com.iretail.experimentation.admin.service.ExperimentAdminService;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Registered only when {@code iretail.experimentation.admin.enabled=true} in a servlet application. */
@RestController
@RequestMapping("/admin/experiments")
public class ExperimentAdminController {

    private final ExperimentAdminService service;

    public ExperimentAdminController(ExperimentAdminService service) {
        this.service = service;
    }

    @GetMapping
    public List<ExperimentDto> list() {
        return service.list();
    }

    @GetMapping("/{key}")
    public ExperimentDto get(@PathVariable String key) {
        return service.get(key);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ExperimentDto create(@RequestBody CreateExperimentRequest request) {
        return service.create(request);
    }

    @PutMapping("/{key}/enabled")
    public ExperimentDto setEnabled(@PathVariable String key, @RequestBody EnabledRequest request) {
        return service.setEnabled(key, request.enabled());
    }

    @PutMapping("/{key}/variants")
    public ExperimentDto rollout(@PathVariable String key, @RequestBody List<VariantDto> variants) {
        return service.rollout(key, variants);
    }

    @ExceptionHandler(ExperimentAdminException.class)
    public ResponseEntity<Map<String, String>> onAdminError(ExperimentAdminException e) {
        return ResponseEntity.status(e.status()).body(Map.of("error", e.getMessage()));
    }
}
