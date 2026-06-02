package com.tcs.backnegocio.service;

import com.tcs.backnegocio.dto.arquivo.ArquivoResponseDTO;
import com.tcs.backnegocio.dto.arquivo.ArquivoDownloadDTO;
import com.tcs.backnegocio.dto.arquivo.ArquivoUploadResponseDTO;
import com.tcs.backnegocio.entity.Arquivo;
import com.tcs.backnegocio.entity.DocumentStatus;
import com.tcs.backnegocio.entity.Equipe;
import com.tcs.backnegocio.entity.Folder;
import com.tcs.backnegocio.exception.BusinessException;
import com.tcs.backnegocio.exception.ResourceNotFoundException;
import com.tcs.backnegocio.repository.ArquivoRepository;
import com.tcs.backnegocio.repository.DocumentStatusRepository;
import com.tcs.backnegocio.repository.EquipeRepository;
import com.tcs.backnegocio.repository.FolderRepository;
import com.tcs.backnegocio.storage.LocalStorageService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class ArquivoService {

    private static final Logger log = LoggerFactory.getLogger(ArquivoService.class);
    private static final String STATUS_UPLOADED = "UPLOADED";

    private final ArquivoRepository arquivoRepository;
    private final FolderRepository folderRepository;
    private final EquipeRepository equipeRepository;
    private final DocumentStatusRepository documentStatusRepository;
    private final LocalStorageService localStorageService;
    private final EquipeAccessService equipeAccessService;
    private final DocumentJobPublisher documentJobPublisher;

    @Transactional
    public ArquivoUploadResponseDTO upload(String destinationPath, MultipartFile file) {
        ResolvedPath resolvedPath = resolveAuthorizedPath(destinationPath);

        String fileName = file.getOriginalFilename();
        if (fileName == null || fileName.isBlank()) {
            throw new BusinessException("File name is required");
        }

        String savedPath = localStorageService.save(file, resolvedPath.normalizedPath());

        return ArquivoUploadResponseDTO.builder()
                .nome(fileName)
                .path(savedPath)
                .tamanho(file.getSize())
                .tipo(Objects.requireNonNullElse(file.getContentType(), "application/octet-stream"))
                .caminhoBase(resolvedPath.caminhoBase())
                .build();
    }

    public ArquivoResponseDTO findById(Integer id) {
        Arquivo arquivo = getActiveArquivoOrThrow(id);

        return toResponse(arquivo);
    }

    public ArquivoDownloadDTO downloadByPath(String path) {
        ResolvedPath resolvedPath = resolveAuthorizedPath(path);

        byte[] conteudo = localStorageService.load(resolvedPath.normalizedPath());
        String nome = Paths.get(resolvedPath.normalizedPath()).getFileName().toString();

        return ArquivoDownloadDTO.builder()
            .nome(nome)
            .path(resolvedPath.normalizedPath())
            .tipo("application/octet-stream")
            .tamanho((long) conteudo.length)
            .conteudo(conteudo)
            .build();
    }

    public List<ArquivoResponseDTO> findByFolder(Integer folderId) {
        getActiveFolderOrThrow(folderId);

        return arquivoRepository.findByFolderIdAndDeletedFalse(folderId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public void softDelete(Integer id) {
        Arquivo arquivo = getArquivoOrThrowWithAccess(id);

        if (Boolean.TRUE.equals(arquivo.getDeleted())) {
            throw new BusinessException("File is already deleted");
        }

        arquivo.setDeleted(true);
        arquivoRepository.save(arquivo);
    }

    @Transactional
    public void restore(Integer id) {
        Arquivo arquivo = getArquivoOrThrowWithAccess(id);

        if (!Boolean.TRUE.equals(arquivo.getDeleted())) {
            throw new BusinessException("File is not deleted");
        }

        if (Boolean.TRUE.equals(arquivo.getFolder().getDeleted())) {
            throw new BusinessException("Cannot restore file while folder is deleted");
        }

        if (arquivoRepository.existsActiveByNameAndFolder(arquivo.getNome(), arquivo.getFolder().getId())) {
            throw new BusinessException("A file with same name already exists in this folder", HttpStatus.CONFLICT);
        }

        arquivo.setDeleted(false);
        arquivoRepository.save(arquivo);
    }

    @Transactional
    public ArquivoResponseDTO updateStatus(Integer arquivoId, Integer requestedStatusId) {
        if (requestedStatusId == null) {
            throw new BusinessException("statusId is required", HttpStatus.BAD_REQUEST);
        }

        Arquivo arquivo = getActiveArquivoWithoutAccessOrThrow(arquivoId);

        DocumentStatus status = documentStatusRepository.findById(requestedStatusId)
                .orElseThrow(() -> new ResourceNotFoundException("Document status not found with id: " + requestedStatusId));

        arquivo.setStatus(status);
        Arquivo saved = arquivoRepository.save(arquivo);
        return toResponse(saved);
    }

    @Transactional
    public void enqueueForProcessing(Integer arquivoId) {
        Arquivo arquivo = getArquivoOrThrowWithAccess(arquivoId);

        if (Boolean.TRUE.equals(arquivo.getDeleted())) {
            throw new BusinessException("Cannot enqueue deleted file", HttpStatus.BAD_REQUEST);
        }

        if (arquivo.getPath() == null || arquivo.getPath().isBlank()) {
            throw new BusinessException("File path is required to enqueue processing", HttpStatus.BAD_REQUEST);
        }

        DocumentStatus uploadedStatus = documentStatusRepository.findByStatusName(STATUS_UPLOADED)
                .orElseThrow(() -> new BusinessException("Document status 'UPLOADED' is not configured", HttpStatus.INTERNAL_SERVER_ERROR));

        if (arquivo.getStatus() == null || !STATUS_UPLOADED.equals(arquivo.getStatus().getStatusName())) {
            arquivo.setStatus(uploadedStatus);
            arquivo = arquivoRepository.save(arquivo);
        }

        documentJobPublisher.enqueueDocument(arquivo.getId(), arquivo.getPath());
        log.info("event=document_job_enqueued documentId={} filePath={}", arquivo.getId(), arquivo.getPath());
    }

    private Folder getActiveFolderOrThrow(Integer folderId) {
        Folder folder = folderRepository.findByIdAndDeletedFalse(folderId)
                .orElseThrow(() -> new ResourceNotFoundException("Active folder not found with id: " + folderId));
        equipeAccessService.validateCurrentUserAccess(folder.getEquipe().getId());
        return folder;
    }

    private Arquivo getActiveArquivoOrThrow(Integer id) {
        Arquivo arquivo = arquivoRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Active file not found with id: " + id));
        equipeAccessService.validateCurrentUserAccess(arquivo.getFolder().getEquipe().getId());
        return arquivo;
    }

    private Arquivo getActiveArquivoWithoutAccessOrThrow(Integer id) {
        return arquivoRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Active file not found with id: " + id));
    }

    private Arquivo getArquivoOrThrowWithAccess(Integer id) {
        Arquivo arquivo = arquivoRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("File not found with id: " + id));
        equipeAccessService.validateCurrentUserAccess(arquivo.getFolder().getEquipe().getId());
        return arquivo;
    }

    private ResolvedPath resolveAuthorizedPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            throw new BusinessException("Path is required", HttpStatus.BAD_REQUEST);
        }

        Path normalized = Paths.get(rawPath).normalize().toAbsolutePath();
        List<Integer> accessibleEquipeIds = equipeAccessService.getAccessibleEquipeIdsForCurrentUser();
        List<Equipe> accessibleEquipes = equipeRepository.findAllById(accessibleEquipeIds);

        for (Equipe equipe : accessibleEquipes) {
            if (equipe.getCaminhoBase() == null || equipe.getCaminhoBase().isBlank()) {
                continue;
            }

            Path base = Paths.get(equipe.getCaminhoBase()).normalize().toAbsolutePath();
            if (normalized.startsWith(base)) {
                return new ResolvedPath(normalized.toString(), base.toString());
            }
        }

        throw new BusinessException("Path is outside allowed directories for the current user", HttpStatus.FORBIDDEN);
    }

    private record ResolvedPath(String normalizedPath, String caminhoBase) {
    }

    private ArquivoResponseDTO toResponse(Arquivo arquivo) {
        return ArquivoResponseDTO.builder()
                .id(arquivo.getId())
                .nome(arquivo.getNome())
                .path(arquivo.getPath())
                .fileHash(arquivo.getFileHash())
                .contentHash(arquivo.getContentHash())
                .tamanho(arquivo.getTamanho())
                .tipo(arquivo.getTipo())
                .folderId(arquivo.getFolder().getId())
                .statusId(arquivo.getStatus().getId())
                .statusName(arquivo.getStatus().getStatusName())
                .totalChunks(arquivo.getTotalChunks())
                .deleted(arquivo.getDeleted())
                .dataUpload(arquivo.getDataUpload())
                .updatedAt(arquivo.getUpdatedAt())
                .build();
    }

    private String sha256Hex(byte[] input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input);
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new BusinessException("SHA-256 algorithm is not available", HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }
}
