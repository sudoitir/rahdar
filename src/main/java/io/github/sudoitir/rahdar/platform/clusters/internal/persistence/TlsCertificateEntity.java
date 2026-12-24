package io.github.sudoitir.rahdar.platform.clusters.internal.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Persistable;

/** Maps {@code tls_certificate}. The id is chosen by the caller, because the private key is sealed to it. */
@Entity
@Table(name = "tls_certificate")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class TlsCertificateEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    @EqualsAndHashCode.Include
    private UUID id;

    @Column(name = "name", nullable = false, updatable = false)
    private String name;

    @Column(name = "authorities")
    private String authorities;

    @Column(name = "client_chain")
    private String clientChain;

    @Column(name = "sealed")
    private byte[] sealed;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Transient
    private boolean stored;

    public TlsCertificateEntity(UUID id, String name) {
        this.id = id;
        this.name = name;
    }

    public void hold(String authorities, String clientChain, byte[] sealed, Instant at) {
        this.authorities = authorities;
        this.clientChain = clientChain;
        this.sealed = sealed;
        this.updatedAt = at;
    }

    @Override
    public boolean isNew() {
        return !stored;
    }

    @PostLoad
    @PostPersist
    void markStored() {
        stored = true;
    }
}
