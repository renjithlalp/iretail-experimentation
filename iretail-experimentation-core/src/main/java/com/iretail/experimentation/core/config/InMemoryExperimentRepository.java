package com.iretail.experimentation.core.config;

import com.iretail.experimentation.core.api.Experiment;
import com.iretail.experimentation.core.spi.ExperimentRepository;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Non-persistent repository, suitable for tests and single-node setups. */
public final class InMemoryExperimentRepository implements ExperimentRepository {

    private final Map<String, Experiment> store = new ConcurrentHashMap<>();

    @Override
    public Optional<Experiment> findByKey(String key) {
        return Optional.ofNullable(store.get(key));
    }

    @Override
    public List<Experiment> findAll() {
        return store.values().stream().sorted(Comparator.comparing(Experiment::key)).toList();
    }

    @Override
    public void save(Experiment experiment) {
        store.put(experiment.key(), experiment);
    }
}
