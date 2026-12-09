package br.com.licitahub.business;

import br.com.licitahub.business.BusinessModels.PersonalDashboard;
import br.com.licitahub.business.BusinessModels.WorkspaceList;
import br.com.licitahub.business.BusinessModels.WorkspaceView;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
class WorkspaceService {
    private final BusinessRepository repository;
    private final TenantContextResolver tenants;
    private final boolean demoEnabled;

    WorkspaceService(BusinessRepository repository, TenantContextResolver tenants,
            @Value("${licitahub.demo.enabled:false}") boolean demoEnabled) {
        this.repository = repository;
        this.tenants = tenants;
        this.demoEnabled = demoEnabled;
    }

    @Transactional
    WorkspaceList list(UUID userId) {
        tenants.requireActiveAccount(userId);
        repository.ensurePersonalWorkspace(userId);
        List<WorkspaceView> items = new ArrayList<>();
        items.add(repository.personalWorkspace(userId));
        items.addAll(repository.accessibleWorkspaces(userId).stream()
                .filter(item -> demoEnabled || !"DEMO".equals(item.type())).toList());
        return new WorkspaceList(List.copyOf(items), demoEnabled);
    }

    @Transactional
    WorkspaceView createDemo(UUID userId) {
        tenants.requireActiveAccount(userId);
        if (!demoEnabled) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        UUID businessId = repository.demoBusiness(userId).orElseGet(() -> {
            UUID id = UUID.randomUUID();
            repository.createDemoWorkspace(id, userId);
            return id;
        });
        return repository.accessibleWorkspaces(userId).stream()
                .filter(item -> item.id().equals(businessId)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @Transactional(readOnly = true)
    PersonalDashboard personalDashboard(UUID userId, UUID workspaceId) {
        tenants.requireActiveAccount(userId);
        UUID owner = repository.personalWorkspaceOwner(workspaceId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!owner.equals(userId)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        return new PersonalDashboard(repository.personalWorkspace(userId), List.of());
    }
}
