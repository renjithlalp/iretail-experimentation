package com.iretail.experimentation.admin.service;

import com.iretail.experimentation.admin.api.CreateExperimentRequest;
import com.iretail.experimentation.admin.api.ExperimentAdminException;
import com.iretail.experimentation.admin.api.ExperimentDto;
import com.iretail.experimentation.admin.api.VariantDto;
import com.iretail.experimentation.core.api.Experiment;
import com.iretail.experimentation.core.api.Variant;
import com.iretail.experimentation.core.spi.Clock;
import com.iretail.experimentation.core.spi.ExperimentRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Lifecycle, rollout and validation rules for experiments. Free of web types. */
public class ExperimentAdminService {

    private static final Pattern KEY_PATTERN = Pattern.compile("[a-z0-9][a-z0-9._-]{1,63}");

    private final ExperimentRepository repository;
    private final Clock clock;
    private final AuditTrail audit;

    public ExperimentAdminService(ExperimentRepository repository, Clock clock, AuditTrail audit) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.audit = Objects.requireNonNull(audit, "audit");
    }

    public List<ExperimentDto> list() {
        return repository.findAll().stream()
                .sorted(Comparator.comparing(Experiment::key))
                .map(ExperimentAdminService::toDto)
                .toList();
    }

    public ExperimentDto get(String key) {
        return toDto(find(key));
    }

    public ExperimentDto create(CreateExperimentRequest request) {
        if (request == null) {
            throw ExperimentAdminException.badRequest("request body is required");
        }
        validateKey(request.key());
        if (repository.findByKey(request.key()).isPresent()) {
            throw ExperimentAdminException.conflict("experiment already exists: " + request.key());
        }
        Experiment created = new Experiment(request.key(), request.enabled(),
                validateVariants(request.variants()), request.targeting());
        repository.save(created);
        audit.record(new AuditTrail.Entry("CREATE", created.key(), clock.now()));
        return toDto(created);
    }

    public ExperimentDto setEnabled(String key, boolean enabled) {
        Experiment updated = find(key).withEnabled(enabled);
        repository.save(updated);
        audit.record(new AuditTrail.Entry(enabled ? "ENABLE" : "DISABLE", key, clock.now()));
        return toDto(updated);
    }

    /** Replaces the variant weights; this is how traffic is ramped up or rolled back. */
    public ExperimentDto rollout(String key, List<VariantDto> variants) {
        Experiment updated = find(key).withVariants(validateVariants(variants));
        repository.save(updated);
        audit.record(new AuditTrail.Entry("ROLLOUT", key, clock.now()));
        return toDto(updated);
    }

    private Experiment find(String key) {
        return repository.findByKey(key)
                .orElseThrow(() -> ExperimentAdminException.notFound("experiment not found: " + key));
    }

    static void validateKey(String key) {
        if (key == null || !KEY_PATTERN.matcher(key).matches()) {
            throw ExperimentAdminException.badRequest("invalid experiment key: " + key
                    + " (use 2-64 chars: a-z, 0-9, '.', '_', '-')");
        }
    }

    static List<Variant> validateVariants(List<VariantDto> dtos) {
        if (dtos == null || dtos.isEmpty()) {
            throw ExperimentAdminException.badRequest("at least one variant is required");
        }
        Set<String> seen = new HashSet<>();
        List<Variant> variants = new ArrayList<>();
        long totalWeight = 0;
        for (VariantDto dto : dtos) {
            if (dto == null || dto.key() == null || dto.key().isBlank()) {
                throw ExperimentAdminException.badRequest("variant key must not be blank");
            }
            if (dto.weight() < 0) {
                throw ExperimentAdminException.badRequest("weight must be >= 0 for variant " + dto.key());
            }
            if (!seen.add(dto.key())) {
                throw ExperimentAdminException.badRequest("duplicate variant key: " + dto.key());
            }
            totalWeight += dto.weight();
            variants.add(new Variant(dto.key(), dto.weight()));
        }
        if (totalWeight <= 0) {
            throw ExperimentAdminException.badRequest("total weight must be greater than 0");
        }
        return variants;
    }

    private static ExperimentDto toDto(Experiment experiment) {
        List<VariantDto> variants = experiment.variants().stream()
                .map(v -> new VariantDto(v.key(), v.weight()))
                .toList();
        return new ExperimentDto(experiment.key(), experiment.enabled(), variants, experiment.targeting());
    }
}
