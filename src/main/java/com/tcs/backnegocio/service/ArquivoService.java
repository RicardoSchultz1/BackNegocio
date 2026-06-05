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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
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

    public ArquivoResponseDTO findByPath(String path) {
        ResolvedPath resolvedPath = resolveAuthorizedPath(path);

        Arquivo arquivo = arquivoRepository.findByPathAndDeletedFalse(resolvedPath.normalizedPath())
                .orElseThrow(() -> new ResourceNotFoundException("Active file not found with path: " + resolvedPath.normalizedPath()));

        equipeAccessService.validateCurrentUserAccess(arquivo.getFolder().getEquipe().getId());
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

    public List<ArquivoResponseDTO> findByFolderPath(String path) {
        Folder folder = resolveFolderByPath(path);
        return findByFolder(folder.getId());
    }

    @Transactional
    public void softDelete(Integer id) {
        Arquivo arquivo = getArquivoOrThrowWithAccess(id);

        Path sourcePath = getAbsoluteFilePath(arquivo);
        Path trashPath = getTrashFilePath(arquivo, sourcePath.getFileName().toString());

        try {
            Files.createDirectories(trashPath.getParent());
            Files.move(sourcePath, trashPath);
            Files.writeString(getTrashMetadataPath(arquivo), sourcePath.toString(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new BusinessException("Nao foi possivel excluir o arquivo no disco: " + ex.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    @Transactional
    public void softDeleteByPath(String path) {
        Arquivo arquivo = getArquivoByPathOrThrowWithAccess(path);
        softDelete(arquivo.getId());
    }

    @Transactional
    public void restore(Integer id) {
        Arquivo arquivo = getArquivoOrThrowWithAccess(id);

        Path trashMetadataPath = getTrashMetadataPath(arquivo);
        if (!Files.exists(trashMetadataPath)) {
            throw new BusinessException("File is not deleted");
        }

        try {
            String originalPath = Files.readString(trashMetadataPath).trim();
            Path trashFilePath = getTrashFilePath(arquivo, Paths.get(originalPath).getFileName().toString());
            Files.createDirectories(Paths.get(originalPath).getParent());
            Files.move(trashFilePath, Paths.get(originalPath));
            Files.deleteIfExists(trashMetadataPath);
            cleanupEmptyParents(trashFilePath.getParent());
        } catch (IOException ex) {
            throw new BusinessException("Nao foi possivel restaurar o arquivo no disco: " + ex.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    @Transactional
    public void restoreByPath(String path) {
        Arquivo arquivo = getArquivoByPathOrThrowWithAccess(path);
        restore(arquivo.getId());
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
    public ArquivoResponseDTO updateStatus(String path, Integer requestedStatusId) {
        Arquivo arquivo = getArquivoByPathOrThrowWithAccess(path);
        return updateStatus(arquivo.getId(), requestedStatusId);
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

    @Transactional
    public void enqueueForProcessing(String path) {
        Arquivo arquivo = getArquivoByPathOrThrowWithAccess(path);
        enqueueForProcessing(arquivo.getId());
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

    private Arquivo getArquivoByPathOrThrowWithAccess(String path) {
        ResolvedPath resolvedPath = resolveAuthorizedPath(path);

        Arquivo arquivo = arquivoRepository.findByPathAndDeletedFalse(resolvedPath.normalizedPath())
                .orElseThrow(() -> new ResourceNotFoundException("Active file not found with path: " + resolvedPath.normalizedPath()));

        equipeAccessService.validateCurrentUserAccess(arquivo.getFolder().getEquipe().getId());
        validatePathBelongsToTeam(arquivo.getPath(), arquivo.getFolder().getEquipe());
        return arquivo;
    }

    private Folder resolveFolderByPath(String rawPath) {
        String normalizedPath = resolveAuthorizedPath(rawPath).normalizedPath();
        List<Integer> accessibleEquipeIds = equipeAccessService.getAccessibleEquipeIdsForCurrentUser();

        for (Equipe equipe : equipeRepository.findAllById(accessibleEquipeIds)) {
            Path teamBase = Paths.get(equipe.getCaminhoBase()).normalize().toAbsolutePath();
            Path absolutePath = Paths.get(normalizedPath).normalize().toAbsolutePath();

            if (!isSameOrChildPath(absolutePath, teamBase)) {
                continue;
            }

            Folder root = folderRepository.findRootByEquipeId(equipe.getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Root folder not found for equipe id: " + equipe.getId()));

            if (absolutePath.equals(teamBase)) {
                return root;
            }

            Path relative = teamBase.relativize(absolutePath);
            Folder current = root;
            for (Path segment : relative) {
                String segmentName = segment.toString();
                Folder next = folderRepository.findByParentIdAndDeletedFalse(current.getId())
                        .stream()
                        .filter(child -> child.getNome().equals(segmentName))
                        .findFirst()
                        .orElseThrow(() -> new ResourceNotFoundException("Folder not found with path: " + rawPath));
                current = next;
            }

            return current;
        }

        throw new ResourceNotFoundException("Folder not found with path: " + rawPath);
    }

    private Arquivo getArquivoOrThrowWithAccess(Integer id) {
        Arquivo arquivo = arquivoRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("File not found with id: " + id));
        equipeAccessService.validateCurrentUserAccess(arquivo.getFolder().getEquipe().getId());
        validatePathBelongsToTeam(arquivo.getPath(), arquivo.getFolder().getEquipe());
        return arquivo;
    }

    private Path getAbsoluteFilePath(Arquivo arquivo) {
        if (arquivo.getPath() == null || arquivo.getPath().isBlank()) {
            throw new BusinessException("File path is required", HttpStatus.BAD_REQUEST);
        }

        Path filePath = Paths.get(arquivo.getPath()).normalize().toAbsolutePath();
        validatePathBelongsToTeam(filePath.toString(), arquivo.getFolder().getEquipe());
        return filePath;
    }

    private Path getTrashRoot(Equipe equipe) {
        Path base = Paths.get(equipe.getCaminhoBase()).normalize().toAbsolutePath();
        return base.resolve(".backnegocio-trash/files").normalize().toAbsolutePath();
    }

    private Path getTrashFilePath(Arquivo arquivo, String fileName) {
        return getTrashRoot(arquivo.getFolder().getEquipe()).resolve(String.valueOf(arquivo.getId())).resolve(fileName);
    }

    private Path getTrashMetadataPath(Arquivo arquivo) {
        return getTrashRoot(arquivo.getFolder().getEquipe()).resolve(String.valueOf(arquivo.getId())).resolve("metadata.txt");
    }

    private void cleanupEmptyParents(Path directory) {
        if (directory == null) {
            return;
        }

        try {
            Path current = directory;
            while (current != null && Files.isDirectory(current)) {
                try (var entries = Files.list(current)) {
                    if (entries.findAny().isPresent()) {
                        break;
                    }
                }
                Files.deleteIfExists(current);
                current = current.getParent();
            }
        } catch (IOException ex) {
            log.warn("Nao foi possivel limpar diretorios vazios apos restore: {}", ex.getMessage());
        }
    }

    private void validatePathBelongsToTeam(String path, Equipe equipe) {
        if (path == null || path.isBlank()) {
            throw new BusinessException("Path is required", HttpStatus.BAD_REQUEST);
        }

        Path normalized = Paths.get(path).normalize().toAbsolutePath();
        Path base = Paths.get(equipe.getCaminhoBase()).normalize().toAbsolutePath();
        if (!isSameOrChildPath(normalized, base)) {
            throw new BusinessException("Path is outside allowed directories for the current user", HttpStatus.FORBIDDEN);
        }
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
            if (isSameOrChildPath(normalized, base)) {
                return new ResolvedPath(normalized.toString(), base.toString());
            }
        }

        throw new BusinessException("Path is outside allowed directories for the current user", HttpStatus.FORBIDDEN);
    }

    private boolean isSameOrChildPath(Path candidate, Path base) {
        String candidateValue = candidate.normalize().toAbsolutePath().toString().replace('\\', '/').toLowerCase(Locale.ROOT);
        String baseValue = base.normalize().toAbsolutePath().toString().replace('\\', '/').toLowerCase(Locale.ROOT);

        return candidateValue.equals(baseValue) || candidateValue.startsWith(baseValue + "/");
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
