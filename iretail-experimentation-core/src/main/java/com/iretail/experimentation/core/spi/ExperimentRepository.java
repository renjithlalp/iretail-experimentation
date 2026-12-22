package com.iretail.experimentation.core.spi;

import com.iretail.experimentation.core.api.Experiment;
import java.util.List;
import java.util.Optional;

/** Port for experiment storage. Implementations live outside core (in-memory, JDBC, ...). */
public interface ExperimentRepository {

    Optional<Experiment> findByKey(String key);

    List<Experiment> findAll();

    void save(Experiment experiment);
}
