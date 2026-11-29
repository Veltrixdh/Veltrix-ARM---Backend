package com.veltrix.suite.controller;

import com.veltrix.suite.model.Project;
import com.veltrix.suite.repository.ProjectRepository;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping({"/organizations/{organizationId}/projects", "/api/organizations/{organizationId}/projects"})
public class ProjectController {

    private final ProjectRepository projectRepository;

    public ProjectController(ProjectRepository projectRepository) {
        this.projectRepository = projectRepository;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> listProjects(
            @PathVariable String organizationId,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(required = false) String q) {

        List<Project> projects = projectRepository.findByOrganizationId(organizationId);
        if (q != null && !q.isBlank()) {
            String query = q.toLowerCase();
            projects = projects.stream()
                    .filter(p -> p.getName().toLowerCase().contains(query) || p.getClientName().toLowerCase().contains(query))
                    .toList();
        }

        List<Map<String, Object>> team = List.of(
                Map.of("id", "team_1", "name", "Carlos Mendoza", "availability", 85, "activeTasks", 3),
                Map.of("id", "team_2", "name", "Ana Torres", "availability", 90, "activeTasks", 2),
                Map.of("id", "team_3", "name", "Laura Díaz", "availability", 70, "activeTasks", 4)
        );

        Map<String, Object> page = Map.of(
                "total", projects.size(),
                "hasMore", false
        );

        return ResponseEntity.ok(Map.of(
                "projects", projects,
                "page", page,
                "team", team
        ));
    }

    @PostMapping("/from-opportunity")
    public ResponseEntity<?> createFromOpportunity(
            @PathVariable String organizationId,
            @RequestBody Map<String, Object> body) {
        String oppId = (String) body.get("opportunityId");
        String id = "prj_" + UUID.randomUUID().toString().substring(0, 8);
        Project project = new Project(id, organizationId, "Proyecto " + (oppId != null ? oppId : "Oportunidad"), "Cliente Corporativo", "Equipo Asignado", 10, "active", LocalDate.now().plusMonths(2));
        projectRepository.save(project);
        return ResponseEntity.status(HttpStatus.CREATED).body(project);
    }

    @PostMapping
    public ResponseEntity<?> createProject(
            @PathVariable String organizationId,
            @RequestBody Map<String, Object> body) {

        String id = "prj_" + UUID.randomUUID().toString().substring(0, 8);
        String name = (String) body.getOrDefault("name", "Nuevo Proyecto");
        String clientName = (String) body.getOrDefault("clientName", "Cliente");
        String responsible = (String) body.getOrDefault("responsible", "Equipo Veltrix");
        int progress = Integer.parseInt(body.getOrDefault("progress", 0).toString());
        String status = (String) body.getOrDefault("status", "active");
        LocalDate dueDate = body.get("dueDate") != null
                ? LocalDate.parse((String) body.get("dueDate"))
                : LocalDate.now().plusMonths(1);

        Project project = new Project(id, organizationId, name, clientName, responsible, progress, status, dueDate);
        projectRepository.save(project);
        return ResponseEntity.status(HttpStatus.CREATED).body(project);
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updateProject(
            @PathVariable String id,
            @RequestBody Map<String, Object> body) {

        return projectRepository.findById(id).map(p -> {
            if (body.get("name") != null) p.setName((String) body.get("name"));
            if (body.get("clientName") != null) p.setClientName((String) body.get("clientName"));
            if (body.get("status") != null) p.setStatus((String) body.get("status"));
            if (body.get("progress") != null) p.setProgress(Integer.parseInt(body.get("progress").toString()));
            if (body.get("dueDate") != null) p.setDueDate(LocalDate.parse((String) body.get("dueDate")));
            projectRepository.save(p);
            return ResponseEntity.ok(p);
        }).orElse(ResponseEntity.notFound().build());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteProject(@PathVariable String id) {
        projectRepository.deleteById(id);
        return ResponseEntity.noContent().build();
    }
}
