package com.iretail.experimentation.admin;

import com.iretail.experimentation.core.ndc.experiment.Cohort;
import com.iretail.experimentation.core.ndc.experiment.DecisionLog;
import com.iretail.experimentation.core.ndc.experiment.Experiment;
import com.iretail.experimentation.core.ndc.experiment.ExperimentResults;
import com.iretail.experimentation.core.ndc.experiment.ExperimentService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The admin operations on A/B experiments, over the experiment library's {@link ExperimentService}. Free of web types:
 * the host serves them as HTTP routes and shows them in the admin UI. Rule violations come back as the library's
 * {@code ExperimentException}, whose reason says whether the request was invalid, unknown or in the wrong state.
 */
public final class ExperimentAdmin {

    private final ExperimentService service;

    public ExperimentAdmin(ExperimentService service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    public List<Map<String, Object>> list() {
        return service.list().stream().map(this::view).toList();
    }

    public Map<String, Object> get(String id) {
        return view(service.get(id));
    }

    public Map<String, Object> create(Experiment.Draft draft) {
        return view(service.create(draft));
    }

    /** Changes a draft or a stopped experiment; {@code version} is the version the change is based on. */
    public Map<String, Object> update(String id, Experiment.Draft draft, Integer version) {
        return view(service.update(id, draft, version));
    }

    public Map<String, Object> schedule(String id, Integer version) {
        return view(service.schedule(id, version));
    }

    public Map<String, Object> stop(String id, Integer version) {
        return view(service.stop(id, version));
    }

    /** Deletes an experiment that is not launched. */
    public void delete(String id) {
        service.delete(id);
    }

    /** The results of an experiment: cohorts, lift, confidence interval, sample-ratio check and verdict. */
    public ExperimentResults results(String id) {
        service.get(id);
        return service.results(id);
    }

    /** The decision log of one experiment, newest first; {@code identifier} and {@code cohort} may be null. */
    public List<DecisionLog.Decision> decisions(String id, String identifier, Cohort cohort, int limit) {
        service.get(id);
        return service.decisions().find(id, identifier, cohort, limit);
    }

    /** The experiment as the admin UI shows it: its definition, what it is doing today and its shopper counts. */
    public Map<String, Object> view(Experiment e) {
        Map<String, Object> shoppers = new LinkedHashMap<>();
        service.shopperCounts(e.id()).forEach((cohort, count) -> shoppers.put(cohort.name(), count));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.id());
        m.put("name", e.name());
        m.put("description", e.description());
        m.put("lifecycle", e.lifecycle().name());
        m.put("status", service.status(e).name());
        m.put("version", e.version());
        m.put("kind", e.kind());
        m.put("origins", e.origins());
        m.put("destinations", e.destinations());
        m.put("startDate", e.startDate() == null ? null : e.startDate().toString());
        m.put("endDate", e.endDate() == null ? null : e.endDate().toString());
        m.put("testPercent", e.testPercent());
        m.put("discountPercent", e.discountPercent());
        m.put("metric", e.metric());
        m.put("mode", e.mode().name());
        m.put("minimumEffectPercent", e.minimumEffectPercent());
        m.put("fallbackHierarchy", e.fallbackHierarchy().stream().map(Enum::name).toList());
        m.put("promotionCode", e.promotionCode());
        m.put("launchedAt", e.launchedAt() == null ? null : e.launchedAt().toString());
        m.put("stoppedAt", e.stoppedAt() == null ? null : e.stoppedAt().toString());
        m.put("shoppers", shoppers);
        return m;
    }
}
