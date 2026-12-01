package com.veltrix.suite.service;

import com.veltrix.suite.dto.ProjectDtos.*;
import com.veltrix.suite.model.*;
import com.veltrix.suite.repository.*;
import com.veltrix.suite.security.ApiException;
import com.veltrix.suite.security.TenantSecurityService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class ProjectService {

    private static final Set<String> VALID_PROJECT_STATUSES = Set.of("planning", "active", "review", "completed", "blocked");
    private static final Set<String> VALID_TASK_STATUSES = Set.of("todo", "in_progress", "review", "done", "blocked");
    private static final Set<String> VALID_PRIORITIES = Set.of("low", "medium", "high", "urgent");
    private static final Set<String> VALID_AVAILABILITY_STATUSES = Set.of("available", "partial", "ooo");

    private final ProjectRepository projectRepository;
    private final ProjectTaskRepository taskRepository;
    private final ProjectMilestoneRepository milestoneRepository;
    private final OpportunityRepository opportunityRepository;
    private final MembershipRepository membershipRepository;
    private final UserRepository userRepository;
    private final TeamAvailabilityRepository availabilityRepository;
    private final TenantSecurityService tenantSecurity;
    private final AuditService auditService;

    public ProjectService(
            ProjectRepository projectRepository,
            ProjectTaskRepository taskRepository,
            ProjectMilestoneRepository milestoneRepository,
            OpportunityRepository opportunityRepository,
            MembershipRepository membershipRepository,
            UserRepository userRepository,
            TeamAvailabilityRepository availabilityRepository,
            TenantSecurityService tenantSecurity,
            AuditService auditService) {
        this.projectRepository = projectRepository;
        this.taskRepository = taskRepository;
        this.milestoneRepository = milestoneRepository;
        this.opportunityRepository = opportunityRepository;
        this.membershipRepository = membershipRepository;
        this.userRepository = userRepository;
        this.availabilityRepository = availabilityRepository;
        this.tenantSecurity = tenantSecurity;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listProjectsAndTeam(String organizationId, int limit, int offset, String q) {
        tenantSecurity.requireOrgAccess(organizationId, "projects", "projects:read");
        int safeLimit = Math.max(1, Math.min(limit, 200));
        int safeOffset = Math.max(0, offset);

        List<Project> all = projectRepository.findByOrganizationId(organizationId);
        List<ProjectTask> allTasks = taskRepository.findByOrganizationId(organizationId);

        List<Project> filtered = all.stream()
                .filter(p -> {
                    if (q == null || q.isBlank()) return true;
                    String query = q.toLowerCase();
                    return p.getName().toLowerCase().contains(query) || p.getClientName().toLowerCase().contains(query);
                })
                .toList();

        List<ProjectResponse> pageItems = filtered.stream()
                .skip(safeOffset)
                .limit(safeLimit)
                .map(p -> toProjectResponse(p, allTasks))
                .toList();

        List<TeamMemberWorkloadResponse> team = buildTeamWorkload(organizationId, allTasks);

        return Map.of(
                "projects", pageItems,
                "page", Map.of("limit", safeLimit, "offset", safeOffset, "total", filtered.size(), "hasMore", safeOffset + safeLimit < filtered.size()),
                "team", team
        );
    }

    @Transactional
    public ProjectResponse createProject(String organizationId, ProjectCreateRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "projects", "projects:write");
        String status = req.status() != null && !req.status().isBlank() ? req.status().trim().toLowerCase() : "active";
        if (!VALID_PROJECT_STATUSES.contains(status)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STATUS", "Estado de proyecto inválido: " + status);
        }
        String responsibleName = req.responsible() != null && !req.responsible().isBlank() ? req.responsible().trim() : ctx.user().getNombre();
        if (req.responsibleUserId() != null && !req.responsibleUserId().isBlank()) {
            User member = requireTenantMember(organizationId, req.responsibleUserId());
            responsibleName = member.getNombre();
        }

        String id = "prj_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        int progress = req.progress() != null ? req.progress() : 0;
        Project p = new Project(id, organizationId, req.name().trim(), req.clientName().trim(), responsibleName, progress, status,
                req.dueDate() != null ? req.dueDate() : LocalDate.now().plusMonths(1));
        p.setResponsibleUserId(req.responsibleUserId());
        if ("completed".equals(status)) p.setClosedAt(LocalDateTime.now());
        projectRepository.save(p);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "project.create", "projects", id, "Proyecto creado");
        return toProjectResponse(p, Collections.emptyList());
    }

    /**
     * Creates a project from a WON opportunity in the same tenant; idempotent on retry (PRJ-02).
     */
    @Transactional
    public Map<String, Object> createFromOpportunity(String organizationId, String opportunityId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "projects", "projects:write");
        if (opportunityId == null || opportunityId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "OPPORTUNITY_ID_REQUIRED", "El ID de oportunidad es obligatorio.");
        }
        Opportunity opp = opportunityRepository.findById(opportunityId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "OPPORTUNITY_NOT_FOUND", "Oportunidad no encontrada."));
        tenantSecurity.verifyResourceTenant(organizationId, opp.getOrganizationId(), ctx, "projects", opportunityId);

        if (!"won".equalsIgnoreCase(opp.getStage())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "OPPORTUNITY_NOT_WON",
                    "Solo se puede crear un proyecto a partir de una oportunidad ganada (etapa actual: " + opp.getStage() + ").");
        }

        // Idempotent check: return existing project linked to this opportunity
        Optional<Project> existing = projectRepository.findByOrganizationId(organizationId).stream()
                .filter(p -> opportunityId.equals(p.getOpportunityId()))
                .findFirst();
        if (existing.isPresent()) {
            List<ProjectTask> tasks = taskRepository.findByOrganizationIdAndProjectId(organizationId, existing.get().getId());
            return Map.of("project", toProjectResponse(existing.get(), tasks), "idempotentReplay", true);
        }

        String id = "prj_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        Project p = new Project(id, organizationId, "Proyecto - " + opp.getName(),
                opp.getClientName() != null ? opp.getClientName() : "Cliente",
                ctx.user().getNombre(), 0, "planning", LocalDate.now().plusMonths(2));
        p.setOpportunityId(opp.getId());
        p.setResponsibleUserId(ctx.user().getId());
        projectRepository.save(p);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "project.from_opportunity", "projects", id, "Proyecto creado desde oportunidad ganada " + opp.getId());
        return Map.of("project", toProjectResponse(p, Collections.emptyList()), "idempotentReplay", false);
    }

    @Transactional
    public ProjectResponse updateProject(String organizationId, String id, ProjectUpdateRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "projects", "projects:write");
        Project p = projectRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PROJECT_NOT_FOUND", "Proyecto no encontrado."));
        tenantSecurity.verifyResourceTenant(organizationId, p.getOrganizationId(), ctx, "projects", id);

        if (req.status() != null && !req.status().isBlank()) {
            String next = req.status().trim().toLowerCase();
            if (!VALID_PROJECT_STATUSES.contains(next)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STATUS", "Estado inválido: " + next);
            }
            p.setStatus(next);
            if ("completed".equals(next)) {
                p.setProgress(100);
                p.setClosedAt(LocalDateTime.now());
            }
        }
        if (req.name() != null && !req.name().isBlank()) p.setName(req.name().trim());
        if (req.clientName() != null && !req.clientName().isBlank()) p.setClientName(req.clientName().trim());
        if (req.responsibleUserId() != null && !req.responsibleUserId().isBlank()) {
            User member = requireTenantMember(organizationId, req.responsibleUserId());
            p.setResponsibleUserId(member.getId());
            p.setResponsible(member.getNombre());
        } else if (req.responsible() != null && !req.responsible().isBlank()) {
            p.setResponsible(req.responsible().trim());
        }
        if (req.progress() != null) p.setProgress(req.progress());
        if (req.dueDate() != null) p.setDueDate(req.dueDate());
        p.setVersion(p.getVersion() + 1);
        projectRepository.save(p);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "project.update", "projects", id, "Proyecto actualizado");
        return toProjectResponse(p, taskRepository.findByOrganizationIdAndProjectId(organizationId, id));
    }

    @Transactional
    public void deleteProject(String organizationId, String id) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "projects", "projects:write");
        Project p = projectRepository.findById(id)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PROJECT_NOT_FOUND", "Proyecto no encontrado."));
        tenantSecurity.verifyResourceTenant(organizationId, p.getOrganizationId(), ctx, "projects", id);
        projectRepository.delete(p);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "project.delete", "projects", id, "Proyecto eliminado");
    }

    // ── PRJ-03: Tasks & Milestones ───────────────────────────────────────
    @Transactional(readOnly = true)
    public List<TaskResponse> listTasks(String organizationId, String projectId) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "projects", "projects:read");
        Project p = projectRepository.findById(projectId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PROJECT_NOT_FOUND", "Proyecto no encontrado."));
        tenantSecurity.verifyResourceTenant(organizationId, p.getOrganizationId(), ctx, "projects", projectId);
        return taskRepository.findByOrganizationIdAndProjectId(organizationId, projectId).stream()
                .map(t -> toTaskResponse(t, null))
                .toList();
    }

    @Transactional
    public TaskResponse createTask(String organizationId, String projectId, TaskCreateRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "projects", "projects:write");
        Project p = projectRepository.findById(projectId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PROJECT_NOT_FOUND", "Proyecto no encontrado."));
        tenantSecurity.verifyResourceTenant(organizationId, p.getOrganizationId(), ctx, "projects", projectId);

        String status = req.status() != null && !req.status().isBlank() ? req.status().trim().toLowerCase() : "todo";
        if (!VALID_TASK_STATUSES.contains(status)) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TASK_STATUS", "Estado de tarea inválido.");
        String priority = req.priority() != null && !req.priority().isBlank() ? req.priority().trim().toLowerCase() : "medium";
        if (!VALID_PRIORITIES.contains(priority)) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PRIORITY", "Prioridad inválida.");

        String capacityWarning = null;
        if (req.assigneeUserId() != null && !req.assigneeUserId().isBlank()) {
            requireTenantMember(organizationId, req.assigneeUserId());
            capacityWarning = checkCapacityWarning(organizationId, req.assigneeUserId(), req.estimatedHours() != null ? req.estimatedHours() : 4);
        }

        if (req.dependsOnTaskId() != null && !req.dependsOnTaskId().isBlank()) {
            ProjectTask dep = taskRepository.findById(req.dependsOnTaskId())
                    .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DEPENDENCY_NOT_FOUND", "Tarea dependiente no encontrada."));
            tenantSecurity.verifyResourceTenant(organizationId, dep.getOrganizationId(), ctx, "projects", dep.getId());
        }

        String id = "tsk_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        ProjectTask task = new ProjectTask(id, organizationId, projectId, req.title().trim(), req.assigneeUserId(),
                status, priority, req.dueDate(), req.estimatedHours() != null ? req.estimatedHours() : 4, req.dependsOnTaskId());
        taskRepository.save(task);
        recalculateProjectProgress(p);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "task.create", "projects", id, "Tarea creada en proyecto " + projectId);
        return toTaskResponse(task, capacityWarning);
    }

    @Transactional
    public TaskResponse updateTask(String organizationId, String projectId, String taskId, TaskUpdateRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "projects", "projects:write");
        ProjectTask task = taskRepository.findById(taskId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "TASK_NOT_FOUND", "Tarea no encontrada."));
        tenantSecurity.verifyResourceTenant(organizationId, task.getOrganizationId(), ctx, "projects", taskId);

        String capacityWarning = null;
        if (req.assigneeUserId() != null && !req.assigneeUserId().isBlank()) {
            requireTenantMember(organizationId, req.assigneeUserId());
            capacityWarning = checkCapacityWarning(organizationId, req.assigneeUserId(),
                    req.estimatedHours() != null ? req.estimatedHours() : task.getEstimatedHours());
            task.setAssigneeUserId(req.assigneeUserId());
        }
        if (req.dependsOnTaskId() != null && !req.dependsOnTaskId().isBlank()) {
            detectCircularDependency(organizationId, taskId, req.dependsOnTaskId());
            task.setDependsOnTaskId(req.dependsOnTaskId());
        }
        if (req.title() != null && !req.title().isBlank()) task.setTitle(req.title().trim());
        if (req.status() != null && !req.status().isBlank()) {
            String next = req.status().trim().toLowerCase();
            if (!VALID_TASK_STATUSES.contains(next)) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_TASK_STATUS", "Estado de tarea inválido.");
            task.setStatus(next);
        }
        if (req.priority() != null && !req.priority().isBlank()) {
            String next = req.priority().trim().toLowerCase();
            if (!VALID_PRIORITIES.contains(next)) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PRIORITY", "Prioridad inválida.");
            task.setPriority(next);
        }
        if (req.dueDate() != null) task.setDueDate(req.dueDate());
        if (req.estimatedHours() != null) task.setEstimatedHours(req.estimatedHours());
        taskRepository.save(task);

        projectRepository.findById(projectId).ifPresent(this::recalculateProjectProgress);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "task.update", "projects", taskId, "Tarea actualizada");
        return toTaskResponse(task, capacityWarning);
    }

    @Transactional
    public MilestoneResponse createMilestone(String organizationId, String projectId, MilestoneCreateRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "projects", "projects:write");
        Project p = projectRepository.findById(projectId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PROJECT_NOT_FOUND", "Proyecto no encontrado."));
        tenantSecurity.verifyResourceTenant(organizationId, p.getOrganizationId(), ctx, "projects", projectId);

        String id = "mst_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        ProjectMilestone m = new ProjectMilestone(id, organizationId, projectId, req.title().trim(), req.dueDate());
        milestoneRepository.save(m);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "milestone.create", "projects", id, "Hito creado");
        return toMilestoneResponse(m);
    }

    @Transactional
    public MilestoneResponse completeMilestone(String organizationId, String projectId, String milestoneId, MilestoneCompleteRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "projects", "projects:write");
        ProjectMilestone m = milestoneRepository.findById(milestoneId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MILESTONE_NOT_FOUND", "Hito no encontrado."));
        tenantSecurity.verifyResourceTenant(organizationId, m.getOrganizationId(), ctx, "projects", milestoneId);
        m.setCompletedAt(LocalDateTime.now());
        m.setEvidence(req.evidence().trim());
        milestoneRepository.save(m);
        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(), "milestone.complete", "projects", milestoneId, "Hito completado con evidencia");
        return toMilestoneResponse(m);
    }

    // ── EQP-01 & EQP-02: Team Workload & Availability ────────────────────
    @Transactional(readOnly = true)
    public List<TeamMemberWorkloadResponse> getTeamWorkload(String organizationId) {
        tenantSecurity.requireOrgAccess(organizationId, null, "members:read");
        return buildTeamWorkload(organizationId, taskRepository.findByOrganizationId(organizationId));
    }

    @Transactional
    public TeamMemberWorkloadResponse upsertAvailability(String organizationId, String userId, AvailabilityUpsertRequest req) {
        TenantSecurityService.AccessContext ctx = tenantSecurity.requireOrgAccess(organizationId, "projects", "projects:write");
        requireTenantMember(organizationId, userId);

        String status = req.status() != null && !req.status().isBlank() ? req.status().trim().toLowerCase() : "available";
        if (!VALID_AVAILABILITY_STATUSES.contains(status)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STATUS", "Estado de disponibilidad inválido.");
        }
        if (req.absenceStart() != null && req.absenceEnd() != null && req.absenceEnd().isBefore(req.absenceStart())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "La fecha fin de ausencia no puede ser anterior al inicio.");
        }

        TeamAvailability avail = availabilityRepository.findByOrganizationIdAndUserId(organizationId, userId)
                .orElseGet(() -> new TeamAvailability("avl_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10),
                        organizationId, userId, req.weeklyCapacityHours(), status, req.absenceStart(), req.absenceEnd()));
        avail.setWeeklyCapacityHours(req.weeklyCapacityHours());
        avail.setStatus(status);
        avail.setAbsenceStart(req.absenceStart());
        avail.setAbsenceEnd(req.absenceEnd());
        avail.setUpdatedAt(LocalDateTime.now());
        availabilityRepository.save(avail);

        auditService.recordSuccess(organizationId, ctx.user().getId(), ctx.user().getEmail(),
                "team.availability.update", "members", userId, "Disponibilidad actualizada; capacidad=" + req.weeklyCapacityHours() + "h estado=" + status);

        return buildTeamWorkload(organizationId, taskRepository.findByOrganizationId(organizationId)).stream()
                .filter(w -> w.id().equals(userId))
                .findFirst()
                .orElseThrow();
    }

    private List<TeamMemberWorkloadResponse> buildTeamWorkload(String organizationId, List<ProjectTask> allTasks) {
        List<Membership> memberships = membershipRepository.findByOrganizationIdAndActivoTrue(organizationId);
        Map<String, TeamAvailability> availMap = new HashMap<>();
        for (TeamAvailability a : availabilityRepository.findByOrganizationId(organizationId)) {
            availMap.put(a.getUserId(), a);
        }

        List<TeamMemberWorkloadResponse> list = new ArrayList<>();
        for (Membership m : memberships) {
            User u = userRepository.findById(m.getUserId()).orElse(null);
            if (u == null || !u.isActivo()) continue;

            List<ProjectTask> active = allTasks.stream()
                    .filter(t -> u.getId().equals(t.getAssigneeUserId()) && !"done".equalsIgnoreCase(t.getStatus()))
                    .toList();
            int activeTasks = active.size();
            int assignedHours = active.stream().mapToInt(ProjectTask::getEstimatedHours).sum();

            TeamAvailability avail = availMap.get(u.getId());
            Integer capacity = avail != null ? avail.getWeeklyCapacityHours() : null;
            String status = avail != null ? avail.getStatus() : "available";

            Integer availabilityPct = null;
            String label = "No configurada";
            boolean overloaded = false;
            if (capacity != null && capacity > 0) {
                int remaining = Math.max(0, capacity - assignedHours);
                availabilityPct = Math.round((remaining * 100.0f) / capacity);
                overloaded = assignedHours > capacity;
                label = overloaded ? "Sobrecargado (" + assignedHours + "h/" + capacity + "h)" : availabilityPct + "% disponible";
            }

            list.add(new TeamMemberWorkloadResponse(
                    u.getId(), u.getNombre(), u.getEmail(), m.getRol(),
                    activeTasks, assignedHours, capacity, availabilityPct, label, overloaded, status,
                    avail != null ? avail.getAbsenceStart() : null,
                    avail != null ? avail.getAbsenceEnd() : null
            ));
        }
        return list;
    }

    private void detectCircularDependency(String organizationId, String taskId, String candidateDepId) {
        if (taskId.equals(candidateDepId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CIRCULAR_DEPENDENCY", "Una tarea no puede depender de sí misma.");
        }
        Set<String> visited = new HashSet<>();
        visited.add(taskId);
        String current = candidateDepId;
        while (current != null && !current.isBlank()) {
            if (!visited.add(current)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "CIRCULAR_DEPENDENCY", "Dependencia circular detectada entre tareas.");
            }
            ProjectTask next = taskRepository.findById(current).orElse(null);
            if (next == null || !organizationId.equals(next.getOrganizationId())) break;
            current = next.getDependsOnTaskId();
        }
    }

    private String checkCapacityWarning(String organizationId, String userId, int additionalHours) {
        Optional<TeamAvailability> availOpt = availabilityRepository.findByOrganizationIdAndUserId(organizationId, userId);
        if (availOpt.isEmpty()) return null;
        TeamAvailability avail = availOpt.get();
        if ("ooo".equalsIgnoreCase(avail.getStatus())) {
            return "Advertencia: el responsable figura ausente (OOO).";
        }
        if (avail.getWeeklyCapacityHours() != null && avail.getWeeklyCapacityHours() > 0) {
            int currentHours = taskRepository.findByOrganizationIdAndAssigneeUserId(organizationId, userId).stream()
                    .filter(t -> !"done".equalsIgnoreCase(t.getStatus()))
                    .mapToInt(ProjectTask::getEstimatedHours).sum();
            if (currentHours + additionalHours > avail.getWeeklyCapacityHours()) {
                return "Advertencia de sobrecarga: " + (currentHours + additionalHours) + "h asignadas frente a " + avail.getWeeklyCapacityHours() + "h de capacidad.";
            }
        }
        return null;
    }

    private User requireTenantMember(String organizationId, String userId) {
        membershipRepository.findByUserIdAndOrganizationIdAndActivoTrue(userId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MEMBER", "La persona asignada no pertenece a esta organización."));
        return userRepository.findById(userId)
                .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_MEMBER", "Usuario no encontrado."));
    }

    private void recalculateProjectProgress(Project p) {
        List<ProjectTask> tasks = taskRepository.findByOrganizationIdAndProjectId(p.getOrganizationId(), p.getId());
        if (tasks.isEmpty()) return;
        long done = tasks.stream().filter(t -> "done".equalsIgnoreCase(t.getStatus())).count();
        p.setProgress((int) Math.round((done * 100.0) / tasks.size()));
        projectRepository.save(p);
    }

    private ProjectResponse toProjectResponse(Project p, List<ProjectTask> allTasks) {
        List<ProjectTask> projectTasks = allTasks.stream().filter(t -> p.getId().equals(t.getProjectId())).toList();
        long overdue = projectTasks.stream().filter(ProjectTask::isOverdue).count();
        return new ProjectResponse(
                p.getId(), p.getOrganizationId(), p.getName(), p.getClientName(), p.getResponsible(),
                p.getResponsibleUserId(), p.getProgress(), p.getStatus(), p.getDueDate(), p.getOpportunityId(),
                p.getClosedAt() != null ? p.getClosedAt().toString() : null,
                projectTasks.size(), overdue, p.getCreatedAt().toString()
        );
    }

    private TaskResponse toTaskResponse(ProjectTask t, String warning) {
        return new TaskResponse(
                t.getId(), t.getProjectId(), t.getTitle(), t.getAssigneeUserId(), t.getStatus(),
                t.getPriority(), t.getDueDate(), t.getEstimatedHours(), t.getDependsOnTaskId(),
                t.isOverdue(), warning, t.getCreatedAt().toString()
        );
    }

    private MilestoneResponse toMilestoneResponse(ProjectMilestone m) {
        return new MilestoneResponse(
                m.getId(), m.getProjectId(), m.getTitle(), m.getDueDate(),
                m.getCompletedAt() != null ? m.getCompletedAt().toString() : null,
                m.getEvidence(), m.getCreatedAt().toString()
        );
    }
}
