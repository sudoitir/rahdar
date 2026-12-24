package io.github.sudoitir.rahdar.platform.clusters.internal.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

/** {@code tls_certificate} access. */
public interface TlsCertificateRepository extends JpaRepository<TlsCertificateEntity, UUID> {

    List<TlsCertificateEntity> findAllByOrderByNameAsc();

    boolean existsByName(String name);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from TlsCertificateEntity c where c.id = :id")
    Optional<TlsCertificateEntity> lock(UUID id);
}
