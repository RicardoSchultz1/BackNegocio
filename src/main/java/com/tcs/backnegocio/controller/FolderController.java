package com.tcs.backnegocio.controller;

import com.tcs.backnegocio.dto.folder.FolderCreateDTO;
import com.tcs.backnegocio.dto.folder.FolderContentDTO;
import com.tcs.backnegocio.dto.folder.FolderContentRequestDTO;
import com.tcs.backnegocio.dto.folder.FolderMoveDTO;
import com.tcs.backnegocio.dto.folder.FolderResponseDTO;
import com.tcs.backnegocio.dto.folder.FolderSummaryDTO;
import com.tcs.backnegocio.dto.folder.FolderTreeNodeDTO;
import com.tcs.backnegocio.dto.folder.FolderUpdateDTO;
import com.tcs.backnegocio.service.FolderService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/folders")
@RequiredArgsConstructor
public class FolderController {

    private final FolderService folderService;

    @GetMapping("/roots")
    public ResponseEntity<List<FolderSummaryDTO>> findRootFolders() {
        return ResponseEntity.ok(folderService.findRootFolders());
    }

    @PostMapping("/create")
    public ResponseEntity<FolderResponseDTO> create(@Valid @RequestBody FolderCreateDTO dto) {
        return ResponseEntity.status(HttpStatus.CREATED).body(folderService.create(dto));
    }

    @GetMapping("/by-path")
    public ResponseEntity<FolderResponseDTO> findByPath(@RequestParam("path") String path) {
        return ResponseEntity.ok(folderService.findByPath(path));
    }

    @GetMapping("/tree")
    public ResponseEntity<FolderTreeNodeDTO> findTree(@RequestParam("path") String path) {
        return ResponseEntity.ok(folderService.findTreeByPath(path));
    }

    @PostMapping("/content")
    public ResponseEntity<FolderContentDTO> findContent(@Valid @RequestBody FolderContentRequestDTO request) {
        return ResponseEntity.ok(folderService.findContentByPath(request.getPath()));
    }

    @PutMapping("/by-path")
    public ResponseEntity<FolderResponseDTO> update(@Valid @RequestBody FolderUpdateDTO dto) {
        return ResponseEntity.ok(folderService.updateByPath(dto));
    }

    @DeleteMapping("/by-path")
    public ResponseEntity<Void> delete(@RequestParam("path") String path) {
        folderService.softDeleteByPath(path);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/restore/by-path")
    public ResponseEntity<Void> restore(@RequestParam("path") String path) {
        folderService.restoreByPath(path);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/move")
    public ResponseEntity<FolderResponseDTO> move(@Valid @RequestBody FolderMoveDTO dto) {
        return ResponseEntity.ok(folderService.move(dto));
    }
}
