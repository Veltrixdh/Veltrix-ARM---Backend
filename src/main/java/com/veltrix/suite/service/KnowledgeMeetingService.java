package com.veltrix.suite.service;

import com.veltrix.suite.dto.KnowledgeMeetingDtos;
import com.veltrix.suite.security.ApiException;
import com.veltrix.suite.model.*;
import com.veltrix.suite.repository.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class KnowledgeMeetingService {

    private final MeetingRepository meetingRepository;
    private final MeetingCommitmentRepository commitmentRepository;
    private final KnowledgeDocumentRepository knowledgeRepository;
    private final KnowledgeDocumentVersionRepository versionRepository;
    private final ProjectRepository projectRepository;
    private final ProjectTaskRepository projectTaskRepository;
    private final AuditService auditService;

    public KnowledgeMeetingService(
            MeetingRepository meetingRepository,
            MeetingCommitmentRepository commitmentRepository,
            KnowledgeDocumentRepository knowledgeRepository,
            KnowledgeDocumentVersionRepository versionRepository,
            ProjectRepository projectRepository,
            ProjectTaskRepository projectTaskRepository,
            AuditService auditService) {
        this.meetingRepository = meetingRepository;
        this.commitmentRepository = commitmentRepository;
        this.knowledgeRepository = knowledgeRepository;
        this.versionRepository = versionRepository;
        this.projectRepository = projectRepository;
        this.projectTaskRepository = projectTaskRepository;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<Meeting> listMeetings(String organizationId, String q) {
        List<Meeting> meetings = meetingRepository.findByOrganizationId(organizationId);
        if (q != null && !q.isBlank()) {
            String query = q.toLowerCase();
            meetings = meetings.stream()
                    .filter(m -> (m.getTitle() != null && m.getTitle().toLowerCase().contains(query))
                            || (m.getNotes() != null && m.getNotes().toLowerCase().contains(query)))
                    .toList();
        }
        return meetings;
    }

    @Transactional
    public Meeting createMeeting(String organizationId, String actorId, String actorEmail,
                                 KnowledgeMeetingDtos.CreateMeetingRequest req) {
        if (req.externalEventId() != null && !req.externalEventId().isBlank()) {
            Optional<Meeting> existing = meetingRepository
                    .findByOrganizationIdAndExternalEventId(organizationId, req.externalEventId().trim());
            if (existing.isPresent()) {
                return existing.get();
            }
        }

        String id = "mtg_" + UUID.randomUUID().toString().substring(0, 8);
        LocalDateTime startsAt = (req.startsAt() != null && !req.startsAt().isBlank())
                ? LocalDateTime.parse(req.startsAt())
                : LocalDateTime.now();

        Meeting meeting = new Meeting(
                id,
                organizationId,
                req.title().trim(),
                startsAt,
                normalizeCsvList(req.participants()),
                req.notes(),
                req.decisions() != null ? req.decisions() : ""
        );
        meeting.setRecordingConsent(Boolean.TRUE.equals(req.recordingConsent()));
        meeting.setExternalEventId(req.externalEventId() != null && !req.externalEventId().isBlank()
                ? req.externalEventId().trim() : null);
        meeting.setVersion(1);
        meeting.setUpdatedBy(actorEmail);
        meetingRepository.save(meeting);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "meeting.create", "meetings", id, "Reunión creada: " + meeting.getTitle());
        return meeting;
    }

    @Transactional
    public Meeting updateMeeting(String organizationId, String meetingId, String actorId, String actorEmail,
                                 KnowledgeMeetingDtos.UpdateMeetingRequest req) {
        Meeting meeting = meetingRepository.findByIdAndOrganizationId(meetingId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MEETING_NOT_FOUND", "Reunión no encontrada."));
        if (req.title() != null && !req.title().isBlank()) meeting.setTitle(req.title().trim());
        if (req.startsAt() != null && !req.startsAt().isBlank()) meeting.setStartsAt(LocalDateTime.parse(req.startsAt()));
        if (req.participants() != null) meeting.setParticipants(normalizeCsvList(req.participants()));
        if (req.notes() != null) meeting.setNotes(req.notes());
        if (req.decisions() != null) meeting.setDecisions(req.decisions());
        if (req.recordingConsent() != null) meeting.setRecordingConsent(req.recordingConsent());
        meeting.setVersion(meeting.getVersion() + 1);
        meeting.setUpdatedBy(actorEmail);
        meetingRepository.save(meeting);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "meeting.update", "meetings", meetingId, "Reunión actualizada a v" + meeting.getVersion());
        return meeting;
    }

    /**
     * REU-03: Block recording if consent has not been granted.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> startRecording(String organizationId, String meetingId, String actorId, String actorEmail) {
        Meeting meeting = meetingRepository.findByIdAndOrganizationId(meetingId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MEETING_NOT_FOUND", "Reunión no encontrada."));
        if (!meeting.isRecordingConsent()) {
            auditService.recordDenied(organizationId, actorId, actorEmail,
                    "meeting.recording_start", "meetings", meetingId, "Grabación bloqueada sin consentimiento explícito");
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "RECORDING_CONSENT_REQUIRED",
                    "No se puede iniciar la grabación sin consentimiento explícito registrado.");
        }
        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "meeting.recording_start", "meetings", meetingId, "Grabación autorizada");
        return Map.of("meetingId", meetingId, "recordingAllowed", true, "startedAt", LocalDateTime.now().toString());
    }

    @Transactional(readOnly = true)
    public List<MeetingCommitment> listCommitments(String organizationId, String meetingId) {
        meetingRepository.findByIdAndOrganizationId(meetingId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MEETING_NOT_FOUND", "Reunión no encontrada."));
        return commitmentRepository.findByOrganizationIdAndMeetingIdOrderByCreatedAtAsc(organizationId, meetingId);
    }

    /**
     * REU-02: Manual commitment capture (no AI extraction).
     */
    @Transactional
    public MeetingCommitment createCommitment(String organizationId, String meetingId, String actorId, String actorEmail,
                                              KnowledgeMeetingDtos.CreateCommitmentRequest req) {
        meetingRepository.findByIdAndOrganizationId(meetingId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "MEETING_NOT_FOUND", "Reunión no encontrada."));

        MeetingCommitment commitment = new MeetingCommitment(
                "cmt_" + UUID.randomUUID().toString().substring(0, 8),
                organizationId,
                meetingId,
                req.title().trim(),
                req.sourceQuote(),
                req.assigneeUserId(),
                req.dueDate()
        );
        commitmentRepository.save(commitment);
        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "meeting.commitment_create", "meetings", commitment.getId(), "Compromiso manual registrado");
        return commitment;
    }

    @Transactional
    public Map<String, Object> confirmCommitment(String organizationId, String meetingId, String commitmentId,
                                                 String actorId, String actorEmail,
                                                 KnowledgeMeetingDtos.ConfirmCommitmentRequest req) {
        MeetingCommitment commitment = commitmentRepository.findByIdAndOrganizationId(commitmentId, organizationId)
                .filter(c -> c.getMeetingId().equals(meetingId))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "COMMITMENT_NOT_FOUND", "Compromiso no encontrado."));

        if ("confirmed".equals(commitment.getStatus()) && commitment.getCreatedTaskId() != null) {
            return Map.of("commitment", commitment, "taskId", commitment.getCreatedTaskId(), "deduplicated", true);
        }
        if ("rejected".equals(commitment.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, "COMMITMENT_REJECTED", "El compromiso ya fue rechazado.");
        }

        Project project = projectRepository.findById(req.projectId())
                .filter(p -> p.getOrganizationId().equals(organizationId))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PROJECT_NOT_FOUND", "Proyecto no encontrado."));

        ProjectTask task = new ProjectTask();
        task.setId("tsk_" + UUID.randomUUID().toString().substring(0, 8));
        task.setOrganizationId(organizationId);
        task.setProjectId(project.getId());
        task.setTitle(commitment.getTitle());
        task.setAssigneeUserId(req.assigneeUserId() != null ? req.assigneeUserId() : commitment.getAssigneeUserId());
        task.setDueDate(req.dueDate() != null ? req.dueDate() : commitment.getDueDate());
        task.setPriority("medium");
        task.setStatus("todo");
        projectTaskRepository.save(task);

        commitment.setStatus("confirmed");
        commitment.setCreatedTaskId(task.getId());
        commitmentRepository.save(commitment);

        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "meeting.commitment_confirm", "meetings", commitment.getId(),
                "Compromiso convertido en tarea " + task.getId());
        return Map.of("commitment", commitment, "task", task, "taskId", task.getId(), "deduplicated", false);
    }

    @Transactional
    public MeetingCommitment rejectCommitment(String organizationId, String meetingId, String commitmentId,
                                              String actorId, String actorEmail) {
        MeetingCommitment commitment = commitmentRepository.findByIdAndOrganizationId(commitmentId, organizationId)
                .filter(c -> c.getMeetingId().equals(meetingId))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "COMMITMENT_NOT_FOUND", "Compromiso no encontrado."));
        commitment.setStatus("rejected");
        commitmentRepository.save(commitment);
        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "meeting.commitment_reject", "meetings", commitment.getId(), "Compromiso rechazado");
        return commitment;
    }

    // ---- Knowledge & Versioning (KNO-01..02) ----

    @Transactional(readOnly = true)
    public List<KnowledgeDocument> listDocuments(String organizationId, String q, String category, String tag) {
        List<KnowledgeDocument> docs = knowledgeRepository.findByOrganizationId(organizationId);
        if (category != null && !category.isBlank()) {
            docs = docs.stream().filter(d -> category.equalsIgnoreCase(d.getCategory())).toList();
        }
        if (tag != null && !tag.isBlank()) {
            String t = tag.trim().toLowerCase();
            docs = docs.stream().filter(d -> d.getTags() != null && d.getTags().toLowerCase().contains(t)).toList();
        }
        if (q != null && !q.isBlank()) {
            String query = q.toLowerCase();
            docs = docs.stream()
                    .filter(d -> (d.getTitle() != null && d.getTitle().toLowerCase().contains(query))
                            || (d.getContent() != null && d.getContent().toLowerCase().contains(query))
                            || (d.getTags() != null && d.getTags().toLowerCase().contains(query)))
                    .toList();
        }
        return docs;
    }

    @Transactional
    public KnowledgeDocument createDocument(String organizationId, String actorId, String actorEmail,
                                            KnowledgeMeetingDtos.CreateDocumentRequest req) {
        String id = "doc_" + UUID.randomUUID().toString().substring(0, 8);
        String category = (req.category() != null && !req.category().isBlank()) ? req.category().trim() : "General";
        String tags = normalizeCsvList(req.tags());

        KnowledgeDocument doc = new KnowledgeDocument(id, organizationId, req.title().trim(), category,
                req.content() != null ? req.content() : "", tags);
        doc.setVersion(1);
        doc.setSource(req.source() != null && !req.source().isBlank() ? req.source().trim() : "manual");
        doc.setUpdatedAt(LocalDateTime.now());
        knowledgeRepository.save(doc);

        saveVersionSnapshot(doc, actorEmail);
        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "knowledge.create", "knowledge", id, "Documento creado v1");
        return doc;
    }

    @Transactional
    public KnowledgeDocument updateDocument(String organizationId, String documentId, String actorId, String actorEmail,
                                            KnowledgeMeetingDtos.UpdateDocumentRequest req) {
        KnowledgeDocument doc = knowledgeRepository.findByIdAndOrganizationId(documentId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DOCUMENT_NOT_FOUND", "Documento no encontrado."));
        if (req.title() != null && !req.title().isBlank()) doc.setTitle(req.title().trim());
        if (req.category() != null && !req.category().isBlank()) doc.setCategory(req.category().trim());
        if (req.content() != null) doc.setContent(req.content());
        if (req.tags() != null) doc.setTags(normalizeCsvList(req.tags()));
        doc.setVersion(doc.getVersion() + 1);
        doc.setUpdatedAt(LocalDateTime.now());
        knowledgeRepository.save(doc);

        saveVersionSnapshot(doc, actorEmail);
        auditService.recordSuccess(organizationId, actorId, actorEmail,
                "knowledge.update", "knowledge", documentId, "Documento actualizado a v" + doc.getVersion());
        return doc;
    }

    @Transactional(readOnly = true)
    public List<KnowledgeDocumentVersion> listVersions(String organizationId, String documentId) {
        knowledgeRepository.findByIdAndOrganizationId(documentId, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DOCUMENT_NOT_FOUND", "Documento no encontrado."));
        return versionRepository.findByOrganizationIdAndDocumentIdOrderByVersionNumberDesc(organizationId, documentId);
    }

    private void saveVersionSnapshot(KnowledgeDocument doc, String editedBy) {
        KnowledgeDocumentVersion snapshot = new KnowledgeDocumentVersion(
                "docv_" + UUID.randomUUID().toString().substring(0, 8),
                doc.getOrganizationId(),
                doc.getId(),
                doc.getVersion(),
                doc.getTitle(),
                doc.getContent(),
                doc.getTags(),
                editedBy
        );
        versionRepository.save(snapshot);
    }

    private String normalizeCsvList(String input) {
        if (input == null || input.isBlank()) return "";
        return Arrays.stream(input.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .distinct()
                .collect(Collectors.joining(", "));
    }
}
