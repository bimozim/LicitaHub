package br.com.licitahub.business;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class BusinessModels {
    private BusinessModels() { }

    public record CompanyInput(
            @NotBlank @Size(min = 2, max = 200) String legalName,
            @Size(max = 200) String tradeName,
            @Size(max = 18) String cnpj,
            @Size(max = 30) String stateRegistration,
            @Pattern(regexp = "|MEI|MICRO|PEQUENO|MEDIO|GRANDE") String companySize,
            @Size(max = 120) String legalNature,
            @Pattern(regexp = "|[0-9.\\-/ ]{7,12}") String mainCnae,
            @Size(max = 50) List<@Pattern(regexp = "[0-9.\\-/ ]{7,12}") String> secondaryCnaes,
            @Size(max = 30) List<@Size(min = 1, max = 60) String> segments,
            @Email @Size(max = 254) String commercialEmail,
            @Size(max = 24) String phone,
            @Pattern(regexp = "|[0-9.\\- ]{8,10}") String postalCode,
            @Size(max = 180) String street,
            @Size(max = 30) String streetNumber,
            @Size(max = 100) String addressComplement,
            @Size(max = 100) String district,
            @Size(max = 120) String municipality,
            @Pattern(regexp = "|AC|AL|AP|AM|BA|CE|DF|ES|GO|MA|MT|MS|MG|PA|PB|PR|PE|PI|RJ|RN|RS|RO|RR|SC|SP|SE|TO") String stateCode,
            Long version) { }

    public record CompanyView(UUID id, String cnpj, String legalName, String tradeName,
            String stateRegistration, String companySize, String legalNature, String mainCnae,
            List<String> secondaryCnaes, List<String> segments, String commercialEmail, String phone,
            String postalCode, String street, String streetNumber, String addressComplement,
            String district, String municipality, String stateCode, String internalStatus,
            OffsetDateTime createdAt, OffsetDateTime updatedAt, long version, String workspaceKind) { }

    public record MembershipView(UUID businessId, String cnpj, String legalName, String tradeName,
            String role, String state) { }

    public record WorkspaceView(UUID id, String type, String name, String role, UUID businessId, String cnpj) { }
    public record WorkspaceList(List<WorkspaceView> items, boolean demoEnabled) { }
    public record PersonalDashboard(WorkspaceView workspace, List<String> availableAreas) { }

    public record DashboardView(CompanyView company, long activeMembers, long pendingInvitations,
            List<String> missingProfileFields, List<ActivityView> recentActivity) { }

    public record ActivityView(String action, OffsetDateTime occurredAt) { }

    public record MemberView(UUID userId, String email, String role, String state, OffsetDateTime joinedAt) { }

    public record Page<T>(List<T> items, long total, int page, int pageSize) { }

    public record InvitationInput(@NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Pattern(regexp = "ADMIN|MANAGER|ANALYST|VIEWER") String role) { }

    public record InvitationView(UUID id, String email, String role, String status, OffsetDateTime createdAt,
            OffsetDateTime lastSentAt, OffsetDateTime expiresAt, boolean expired) { }

    public record AcceptInvitationInput(@NotBlank @Size(max = 64) String token) { }

    public record RoleInput(@NotBlank @Pattern(regexp = "ADMIN|MANAGER|ANALYST|VIEWER") String role) { }

    public record AcceptInvitationResult(UUID businessId, String legalName, String role) { }
}
