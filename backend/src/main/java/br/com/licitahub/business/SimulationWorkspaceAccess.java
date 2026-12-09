package br.com.licitahub.business;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Resolves a simulation workspace from the current session within the caller's transaction. */
@Component
public class SimulationWorkspaceAccess {
    private static final java.util.Set<String> WRITERS = java.util.Set.of("OWNER", "ADMIN", "MANAGER", "ANALYST");

    public enum FinancialVisibility { FULL, COMMERCIAL_VALUES, PUBLIC_VALUES_ONLY }

    public record Scope(UUID id, boolean personal, boolean realCompany) {}
    private final BusinessRepository repository;
    private final TenantContextResolver tenants;

    SimulationWorkspaceAccess(BusinessRepository repository, TenantContextResolver tenants) {
        this.repository = repository;
        this.tenants = tenants;
    }

    public Scope resolve(UUID user, UUID workspace, boolean write) {
        if (repository.personalWorkspaceOwner(workspace).filter(user::equals).isPresent()) {
            tenants.requireActiveAccount(user);
            return new Scope(workspace, true, false);
        }
        var tenant = tenants.authorizedMembership(user, workspace, write);
        if (write && !WRITERS.contains(tenant.role())) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return new Scope(workspace, false, !repository.isDemo(workspace));
    }

    public boolean isDemoWorkspace(UUID workspace) { return repository.isDemo(workspace); }

    public FinancialVisibility financialVisibility(UUID user, UUID workspace) {
        if (repository.personalWorkspaceOwner(workspace).filter(user::equals).isPresent()) {
            tenants.requireActiveAccount(user);
            return FinancialVisibility.FULL;
        }
        String role = tenants.authorizedMembership(user, workspace, false).role();
        return switch (role) {
            case "OWNER", "ADMIN", "MANAGER" -> FinancialVisibility.FULL;
            case "ANALYST" -> FinancialVisibility.COMMERCIAL_VALUES;
            default -> FinancialVisibility.PUBLIC_VALUES_ONLY;
        };
    }

    public boolean canReadFinancialData(UUID user, UUID workspace) {
        return financialVisibility(user, workspace) == FinancialVisibility.FULL;
    }

    public boolean canReadProposalValues(UUID user, UUID workspace) {
        return financialVisibility(user, workspace) != FinancialVisibility.PUBLIC_VALUES_ONLY;
    }
}
