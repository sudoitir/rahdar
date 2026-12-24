package io.github.sudoitir.rahdar.kernel.security.internal;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.AdministrationAudit;
import io.github.sudoitir.rahdar.kernel.security.SecurityProblems;
import io.github.sudoitir.rahdar.kernel.security.ServiceAccounts;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.ServiceAccountView;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lists and creates service accounts ({@link ServiceAccounts}). Their roles and whether they are disabled change through
 * {@link UserService}, as for any user.
 */
@Service
@RequiredArgsConstructor
public class ServiceAccountService {

    private final AppUserRepository users;
    private final UserService userService;
    private final AdministrationAudit audit;
    private final ActorResolver actors;
    private final ReplicaRegistry replicas;
    private final OperationGate gate;
    private final GatedWrites writes;

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    @Transactional(readOnly = true)
    public List<ServiceAccountView> list() {
        return users.findByProviderIdOrderByUsername(ServiceAccounts.PROVIDER).stream()
                .map(this::toView)
                .toList();
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public ServiceAccountView create(String name) {
        return gatedCreate(new UserOperations.CreateServiceAccount(
                name.strip(), actors.resolve().userId()));
    }

    /** Creates it for whoever asked, not for whoever approved it. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public void replay(UserOperations.CreateServiceAccount p) {
        gatedCreate(p);
    }

    @Gated("service-account.create")
    private ServiceAccountView gatedCreate(UserOperations.CreateServiceAccount p) {
        requireCreatable(p.name());
        return gate.run(Operation.of(p), writes.inTx(() -> createNow(p)));
    }

    private ServiceAccountView createNow(UserOperations.CreateServiceAccount p) {
        requireCreatable(p.name());
        AppUserEntity account = users.save(AppUserEntity.service(p.name(), p.createdBy()));
        audit.changed("SERVICE_ACCOUNT_CREATE", "user", account.getUsername(), null);
        return toView(account);
    }

    /** An older release would count the account as a person who approves or administers. */
    private void requireCreatable(String name) {
        if (!replicas.without(ReplicaRegistry.SERVICE_ACCOUNTS).isEmpty()) {
            throw new ConflictException(
                    SecurityProblems.SERVICE_ACCOUNT_RELEASES_DIFFER,
                    "An older release still runs and would take this account for a person. Finish the upgrade first.");
        }
        if (users.existsByUsernameIgnoreCase(name)) {
            throw new ConflictException(
                    SecurityProblems.DUPLICATE_USERNAME,
                    "A user or service account named '" + name + "' already exists.");
        }
    }

    private ServiceAccountView toView(AppUserEntity account) {
        return new ServiceAccountView(
                account.getId(),
                account.getUsername(),
                account.isDisabled(),
                account.getCreatedAt(),
                account.getCreatedBy() == null
                        ? null
                        : users.findById(account.getCreatedBy())
                                .map(AppUserEntity::getUsername)
                                .orElse(null),
                userService.grantsOf(account.getId()));
    }
}
