package io.github.sudoitir.rahdar.system.activemq.internal.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** {@code activemq_connection} access. */
public interface ActiveMqConnectionRepository extends JpaRepository<ActiveMqConnectionEntity, UUID> {}
