package com.veltrix.suite.controller;

import com.veltrix.suite.dto.ProjectDtos.*;
import com.veltrix.suite.service.ProjectService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping({"/organizations/{organizationId}", "/api/organizations/{organizationId}"})
public class ProjectController {

    private final ProjectService projectService;

    public ProjectController(ProjectService projectService) {
        this.projectService = projectService;
    }

    @GetMapping("/projects")
    public ResponseEntity<Map<String, Object>> listProjects(
            @PathVariable String organizationId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(required = false) String q) {
        return ResponseEntity.ok(projectService.listProjectsAndTeam(organizationId, limit, offset, q));
    }

    @PostMapping("/projects")
    public ResponseEntity<ProjectResponse> createProject(
            @PathVariable String organizationId,
            @Valid @RequestBody ProjectCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(projectService.createProject(organizationId, request));
    }

    @PostMapping("/projects/from-opportunity")
    public ResponseEntity<Map<String, Object>> createFromOpportunity(
            @PathVariable String organizationId,
            @RequestBody Map<String, String> body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(projectService.createFromOpportunity(organizationId, body.get("opportunityId")));
    }

    @RequestMapping(value = "/projects/{id}", method = {RequestMethod.PUT, RequestMethod.PATCH})
    public ResponseEntity<ProjectResponse> updateProject(
            @PathVariable String organizationId,
            @PathVariable String id,
            @Valid @RequestBody ProjectUpdateRequest request) {
        return ResponseEntity.ok(projectService.updateProject(organizationId, id, request));
    }

    @DeleteMapping("/projects/{id}")
    public ResponseEntity<Void> deleteProject(@PathVariable String organizationId, @PathVariable String id) {
        projectService.deleteProject(organizationId, id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/projects/{projectId}/tasks")
    public ResponseEntity<Map<String, List<TaskResponse>>> listTasks(
            @PathVariable String organizationId,
            @PathVariable String projectId) {
        return ResponseEntity.ok(Map.of("tasks", projectService.listTasks(organizationId, projectId)));
    }

    @PostMapping("/projects/{projectId}/tasks")
    public ResponseEntity<TaskResponse> createTask(
            @PathVariable String organizationId,
            @PathVariable String projectId,
            @Valid @RequestBody TaskCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(projectService.createTask(organizationId, projectId, request));
    }

    @RequestMapping(value = "/projects/{projectId}/tasks/{taskId}", method = {RequestMethod.PATCH, RequestMethod.PUT})
    public ResponseEntity<TaskResponse> updateTask(
            @PathVariable String organizationId,
            @PathVariable String projectId,
            @PathVariable String taskId,
            @Valid @RequestBody TaskUpdateRequest request) {
        return ResponseEntity.ok(projectService.updateTask(organizationId, projectId, taskId, request));
    }

    @PostMapping("/projects/{projectId}/milestones")
    public ResponseEntity<MilestoneResponse> createMilestone(
            @PathVariable String organizationId,
            @PathVariable String projectId,
            @Valid @RequestBody MilestoneCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(projectService.createMilestone(organizationId, projectId, request));
    }

    @PostMapping("/projects/{projectId}/milestones/{milestoneId}/complete")
    public ResponseEntity<MilestoneResponse> completeMilestone(
            @PathVariable String organizationId,
            @PathVariable String projectId,
            @PathVariable String milestoneId,
            @Valid @RequestBody MilestoneCompleteRequest request) {
        return ResponseEntity.ok(projectService.completeMilestone(organizationId, projectId, milestoneId, request));
    }

    @GetMapping("/team/workload")
    public ResponseEntity<Map<String, List<TeamMemberWorkloadResponse>>> getTeamWorkload(@PathVariable String organizationId) {
        return ResponseEntity.ok(Map.of("team", projectService.getTeamWorkload(organizationId)));
    }

    @PutMapping("/team/{userId}/availability")
    public ResponseEntity<TeamMemberWorkloadResponse> upsertAvailability(
            @PathVariable String organizationId,
            @PathVariable String userId,
            @Valid @RequestBody AvailabilityUpsertRequest request) {
        return ResponseEntity.ok(projectService.upsertAvailability(organizationId, userId, request));
    }
}
