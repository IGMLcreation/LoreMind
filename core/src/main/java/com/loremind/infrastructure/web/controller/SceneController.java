package com.loremind.infrastructure.web.controller;

import com.loremind.application.campaigncontext.SceneService;
import com.loremind.domain.campaigncontext.structure.Scene;
import com.loremind.domain.campaigncontext.structure.SceneType;
import com.loremind.infrastructure.web.dto.campaigncontext.SceneDTO;
import com.loremind.infrastructure.web.mapper.SceneMapper;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * REST Controller pour le contexte Scene.
 */
@RestController
@RequestMapping("/api/scenes")
public class SceneController {

    private final SceneService sceneService;
    private final SceneMapper sceneMapper;

    public SceneController(SceneService sceneService, SceneMapper sceneMapper) {
        this.sceneService = sceneService;
        this.sceneMapper = sceneMapper;
    }

    @PostMapping
    public ResponseEntity<SceneDTO> createScene(@RequestBody SceneDTO sceneDTO) {
        Scene scene = sceneMapper.toDomain(sceneDTO);
        Scene createdScene = sceneService.createScene(scene.getName(), scene.getDescription(), scene.getChapterId(), scene.getOrder(), scene.getIcon());
        return ResponseEntity.ok(sceneMapper.toDTO(createdScene));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SceneDTO> getSceneById(@PathVariable String id) {
        return sceneService.getSceneById(id)
                .map(scene -> ResponseEntity.ok(sceneMapper.toDTO(scene)))
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping
    public ResponseEntity<List<SceneDTO>> getAllScenes(
            @RequestParam(value = "chapterId", required = false) String chapterId) {
        List<Scene> scenes = (chapterId != null && !chapterId.isBlank())
                ? sceneService.getScenesByChapterId(chapterId)
                : sceneService.getAllScenes();
        List<SceneDTO> sceneDTOs = scenes.stream()
                .map(sceneMapper::toDTO)
                .toList();
        return ResponseEntity.ok(sceneDTOs);
    }

    @PutMapping("/{id}")
    public ResponseEntity<SceneDTO> updateScene(@PathVariable String id, @RequestBody SceneDTO sceneDTO) {
        Scene updatedScene = sceneService.updateScene(id, sceneMapper.toDomain(sceneDTO));
        return ResponseEntity.ok(sceneMapper.toDTO(updatedScene));
    }

    /** Donne à la scène un rôle dans la méthode guidée de son chapitre, ou le retire ({@code role} nul ou vide). */
    @PutMapping("/{id}/guided-role")
    public ResponseEntity<SceneDTO> setGuidedRole(@PathVariable String id, @RequestBody GuidedRoleRequest req) {
        if (sceneService.getSceneById(id).isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok(sceneMapper.toDTO(sceneService.setGuidedRole(id, req.role())));
    }

    public record GuidedRoleRequest(String role) {}

    /** Crée, à la fin du chapitre, la scène qui tient un rôle de sa méthode guidée. */
    @PostMapping("/guided")
    public ResponseEntity<SceneDTO> createGuidedScene(@RequestBody GuidedSceneRequest req) {
        Scene created = sceneService.createGuidedScene(req.chapterId(), req.name(), req.type(), req.role());
        return ResponseEntity.ok(sceneMapper.toDTO(created));
    }

    public record GuidedSceneRequest(String chapterId, String name, SceneType type, String role) {}

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteScene(@PathVariable String id) {
        sceneService.deleteScene(id);
        return ResponseEntity.noContent().build();
    }

    /** Réordonne (et déplace) les scènes d'un chapitre : order = position. */
    @PutMapping("/reorder")
    public ResponseEntity<Void> reorder(@RequestBody ReorderRequest req) {
        sceneService.reorderScenes(req.chapterId(), req.orderedIds());
        return ResponseEntity.noContent().build();
    }

    public record ReorderRequest(String chapterId, List<String> orderedIds) {}
}
