package com.tcs.backnegocio.service;

import com.tcs.backnegocio.dto.arquivo.ArquivoResponseDTO;
import com.tcs.backnegocio.dto.folder.ExternalFolderListResponseDTO;
import com.tcs.backnegocio.dto.folder.FolderCreateDTO;
import com.tcs.backnegocio.dto.folder.FolderContentDTO;
import com.tcs.backnegocio.dto.folder.FolderMoveDTO;
import com.tcs.backnegocio.dto.folder.PathNameItemDTO;
import com.tcs.backnegocio.dto.folder.FolderResponseDTO;
import com.tcs.backnegocio.dto.folder.FolderSummaryDTO;
import com.tcs.backnegocio.dto.folder.FolderTreeNodeDTO;
import com.tcs.backnegocio.dto.folder.FolderUpdateDTO;
import com.tcs.backnegocio.entity.Arquivo;
import com.tcs.backnegocio.entity.Equipe;
import com.tcs.backnegocio.entity.Folder;
import com.tcs.backnegocio.exception.BusinessException;
import com.tcs.backnegocio.exception.ResourceNotFoundException;
import com.tcs.backnegocio.repository.ArquivoRepository;
import com.tcs.backnegocio.repository.EquipeRepository;
import com.tcs.backnegocio.repository.FolderFlatProjection;
import com.tcs.backnegocio.repository.FolderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.time.LocalDateTime;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.util.Comparator;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class FolderService {

    private static final String ROOT_NAME = "ROOT";
    private final RestTemplate restTemplate = new RestTemplate();

    private final FolderRepository folderRepository;
    private final EquipeRepository equipeRepository;
    private final ArquivoRepository arquivoRepository;
    private final EquipeAccessService equipeAccessService;

    @Value("${folder.list.url:http://127.0.0.1:8000/listar}")
    private String folderListUrl;

    @Transactional
    public FolderResponseDTO create(FolderCreateDTO dto) {
        Folder parent = getParentFolderForCreate(dto.getParentId(), dto.getEquipeId());
        Integer equipeId = parent.getEquipe().getId();
        Integer parentId = parent != null ? parent.getId() : null;

        if (folderRepository.existsActiveByNameAndParentAndEquipe(dto.getNome(), parentId, equipeId)) {
            throw new BusinessException("Folder name already exists in this parent", HttpStatus.CONFLICT);
        }

        Equipe equipe = equipeRepository.findById(equipeId)
                .orElseThrow(() -> new ResourceNotFoundException("Equipe not found with id: " + equipeId));

        validateProvidedTeamPath(equipe, dto.getCaminhoEquipe());
        ensurePhysicalFolderExists(equipe, parent, dto.getNome());

        Folder folder = Folder.builder()
                .nome(dto.getNome())
                .parent(parent)
                .equipe(equipe)
                .isRoot(false)
                .deleted(false)
                .dataCriacao(LocalDateTime.now())
                .build();

        return toResponse(folderRepository.save(folder));
    }

    @Transactional
    public FolderResponseDTO createRootFolder(Integer equipeId, String nome) {
        equipeAccessService.validateCurrentUserAccess(equipeId);
        folderRepository.findRootByEquipeId(equipeId)
                .ifPresent(root -> {
                    throw new BusinessException("Root folder already exists for this equipe", HttpStatus.CONFLICT);
                });

        Equipe equipe = equipeRepository.findById(equipeId)
                .orElseThrow(() -> new ResourceNotFoundException("Equipe not found with id: " + equipeId));

        ensureTeamBasePathExists(equipe);

        String rootName = (nome == null || nome.isBlank()) ? ROOT_NAME : nome;

        Folder root = Folder.builder()
                .nome(rootName)
                .parent(null)
                .equipe(equipe)
                .isRoot(true)
                .deleted(false)
                .dataCriacao(LocalDateTime.now())
                .build();

        return toResponse(folderRepository.save(root));
    }

    public FolderResponseDTO findById(Integer id) {
        return toResponse(getActiveFolderOrThrow(id));
    }

    public List<FolderSummaryDTO> findRootFolders() {
        List<Integer> equipeIds = equipeAccessService.getAccessibleEquipeIdsForCurrentUser();

        return folderRepository.findRootFoldersByEquipeIds(equipeIds)
                .stream()
                .map(f -> FolderSummaryDTO.builder()
                        .id(f.getId())
                        .nome(f.getNome())
                        .build())
                .toList();
    }

    @Transactional
    public FolderResponseDTO update(Integer id, FolderUpdateDTO dto) {
        Folder folder = getActiveFolderOrThrow(id);

        String oldNome = folder.getNome();

        Integer parentId = folder.getParent() != null ? folder.getParent().getId() : null;
        if (folderRepository.existsActiveByNameAndParentAndEquipe(
                dto.getNome(),
                parentId,
                folder.getEquipe().getId())
                && !dto.getNome().equals(folder.getNome())) {
            throw new BusinessException("Folder name already exists in this parent", HttpStatus.CONFLICT);
        }

        if (!dto.getNome().equals(oldNome) && !Boolean.TRUE.equals(folder.getIsRoot())) {
            movePhysicalFolder(folder, folder.getParent(), dto.getNome());
        }

        folder.setNome(dto.getNome());
        return toResponse(folderRepository.save(folder));
    }

    public FolderTreeNodeDTO findTree(Integer folderId) {
        getActiveFolderOrThrow(folderId);

        List<FolderFlatProjection> folders = folderRepository.findActiveTree(folderId);
        if (folders.isEmpty()) {
            throw new ResourceNotFoundException("Folder tree not found for folder id: " + folderId);
        }

        List<Arquivo> arquivos = arquivoRepository.findAllActiveInFolderTree(folderId);

        Map<Integer, FolderTreeNodeDTO> nodeById = new HashMap<>();
        FolderTreeNodeDTO rootNode = null;

        for (FolderFlatProjection f : folders) {
            FolderTreeNodeDTO node = FolderTreeNodeDTO.builder()
                    .id(f.getId())
                    .nome(f.getNome())
                    .parentId(f.getParentId())
                    .isRoot(f.getIsRoot())
                    .build();
            nodeById.put(f.getId(), node);
        }

        for (FolderTreeNodeDTO node : nodeById.values()) {
            if (node.getParentId() == null) {
                if (node.getId().equals(folderId)) {
                    rootNode = node;
                }
                continue;
            }

            FolderTreeNodeDTO parent = nodeById.get(node.getParentId());
            if (parent != null) {
                parent.getSubfolders().add(node);
            }

            if (node.getId().equals(folderId)) {
                rootNode = node;
            }
        }

        if (rootNode == null) {
            rootNode = nodeById.get(folderId);
        }

        for (Arquivo arquivo : arquivos) {
            FolderTreeNodeDTO folderNode = nodeById.get(arquivo.getFolder().getId());
            if (folderNode != null) {
                folderNode.getArquivos().add(toArquivoResponse(arquivo));
            }
        }

        sortTree(rootNode);
        return rootNode;
    }

    public FolderContentDTO findContentByPath(String path) {
        String normalizedPath = resolveAuthorizedPath(path);

        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);

            HttpEntity<Map<String, String>> entity = new HttpEntity<>(Map.of("path", normalizedPath), headers);

            var response = restTemplate.postForEntity(folderListUrl, entity, ExternalFolderListResponseDTO.class);

            ExternalFolderListResponseDTO body = response.getBody();
            if (body == null) {
                throw new BusinessException("External folder API returned empty response", HttpStatus.BAD_GATEWAY);
            }

            List<PathNameItemDTO> pastas = Objects.requireNonNullElse(body.getPastas(), List.of());
            List<PathNameItemDTO> arquivos = Objects.requireNonNullElse(body.getArquivos(), List.of());

            return FolderContentDTO.builder()
                .path(Objects.requireNonNullElse(body.getPath(), normalizedPath))
                .subpastas(pastas)
                .arquivos(arquivos)
                .quantidadePastas(body.getQuantidadePastas() != null ? body.getQuantidadePastas() : pastas.size())
                .quantidadeArquivos(body.getQuantidadeArquivos() != null ? body.getQuantidadeArquivos() : arquivos.size())
                .build();
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException("Failed to list folder content from external API: " + ex.getMessage(), HttpStatus.BAD_GATEWAY);
        }
    }

    @Transactional
    public void softDelete(Integer id) {
        Folder folder = folderRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Folder not found with id: " + id));

        if (Boolean.TRUE.equals(folder.getIsRoot())) {
            throw new BusinessException("Root folder cannot be deleted", HttpStatus.BAD_REQUEST);
        }

        if (Boolean.TRUE.equals(folder.getDeleted())) {
            throw new BusinessException("Folder is already deleted");
        }

        folderRepository.markSubtreeDeleted(id, true);
        arquivoRepository.markDeletedByFolderSubtree(id, true);
    }

    @Transactional
    public void restore(Integer id) {
        Folder folder = folderRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Folder not found with id: " + id));

        if (!Boolean.TRUE.equals(folder.getDeleted())) {
            throw new BusinessException("Folder is not deleted");
        }

        Folder parent = folder.getParent();
        if (parent != null && Boolean.TRUE.equals(parent.getDeleted())) {
            throw new BusinessException("Cannot restore folder while parent is deleted");
        }

        Integer parentId = parent != null ? parent.getId() : null;
        if (folderRepository.existsActiveByNameAndParentAndEquipe(folder.getNome(), parentId, folder.getEquipe().getId())) {
            throw new BusinessException("A folder with same name already exists in parent", HttpStatus.CONFLICT);
        }

        folderRepository.markSubtreeDeleted(id, false);
        arquivoRepository.markDeletedByFolderSubtree(id, false);
    }

    @Transactional
    public FolderResponseDTO move(FolderMoveDTO dto) {
        Folder folder = getActiveFolderOrThrow(dto.getFolderId());
        Folder newParent = getActiveFolderOrThrow(dto.getNewParentId());

        if (Boolean.TRUE.equals(folder.getIsRoot())) {
            throw new BusinessException("Root folder cannot be moved");
        }

        if (!folder.getEquipe().getId().equals(newParent.getEquipe().getId())) {
            throw new BusinessException("Cannot move folder across equipes");
        }

        if (folder.getId().equals(newParent.getId())) {
            throw new BusinessException("Folder cannot be moved to itself");
        }

        boolean movingInsideOwnTree = folderRepository.isInSubtree(folder.getId(), newParent.getId());
        if (movingInsideOwnTree) {
            throw new BusinessException("Folder cannot be moved into its own subtree");
        }

        if (folderRepository.existsActiveByNameAndParentAndEquipe(
                folder.getNome(),
                newParent.getId(),
                folder.getEquipe().getId())) {
            throw new BusinessException("Folder name already exists in destination", HttpStatus.CONFLICT);
        }

        movePhysicalFolder(folder, newParent, folder.getNome());

        folder.setParent(newParent);
        return toResponse(folderRepository.save(folder));
    }

    @Transactional
    public Folder ensureRootFolder(Integer equipeId) {
        equipeAccessService.validateCurrentUserAccess(equipeId);
        return ensureRootFolderInternal(equipeId);
    }

    @Transactional
    public Folder ensureRootFolderInternal(Integer equipeId) {
        return folderRepository.findRootByEquipeId(equipeId)
            .map(root -> {
                ensureTeamBasePathExists(root.getEquipe());
                return root;
            })
            .orElseGet(() -> {
                    Equipe equipe = equipeRepository.findById(equipeId)
                            .orElseThrow(() -> new ResourceNotFoundException("Equipe not found with id: " + equipeId));

                ensureTeamBasePathExists(equipe);

                    Folder root = Folder.builder()
                            .nome(equipe.getNomeEmpresa())
                            .parent(null)
                            .equipe(equipe)
                            .isRoot(true)
                            .deleted(false)
                            .dataCriacao(LocalDateTime.now())
                            .build();
                    return folderRepository.save(root);
                });
    }

    @Transactional
    public void syncRootFolderNameWithEquipe(Integer equipeId, String nomeEquipe) {
        folderRepository.findRootByEquipeId(equipeId)
                .ifPresent(root -> {
                    root.setNome(nomeEquipe);
                    folderRepository.save(root);
                });
    }

    private Folder getParentFolderForCreate(Integer parentId, Integer equipeId) {
        if (parentId == null) {
            if (equipeId == null) {
                throw new BusinessException("equipeId is required when parentId is not provided", HttpStatus.BAD_REQUEST);
            }
            return ensureRootFolder(equipeId);
        }

        Folder parent = getActiveFolderOrThrow(parentId);
        if (equipeId != null && !parent.getEquipe().getId().equals(equipeId)) {
            throw new BusinessException("Provided equipeId does not match parent folder equipe", HttpStatus.BAD_REQUEST);
        }
        if (Boolean.TRUE.equals(parent.getDeleted())) {
            throw new BusinessException("Cannot create folder inside a deleted folder");
        }
        return parent;
    }

    private Folder getActiveFolderOrThrow(Integer id) {
        Folder folder = folderRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Active folder not found with id: " + id));
        equipeAccessService.validateCurrentUserAccess(folder.getEquipe().getId());
        return folder;
    }

    private String resolveAuthorizedPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            throw new BusinessException("path is required", HttpStatus.BAD_REQUEST);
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
                return normalized.toString();
            }
        }

        throw new BusinessException("Path is outside allowed directories for the current user", HttpStatus.FORBIDDEN);
    }

    private void validateProvidedTeamPath(Equipe equipe, String providedPath) {
        Path expected = getNormalizedTeamBasePath(equipe);
        Path provided = getNormalizedAbsolutePath(providedPath, "Caminho da equipe informado e invalido");

        if (!expected.equals(provided)) {
            throw new BusinessException("Caminho da equipe informado nao corresponde ao caminho configurado para a equipe", HttpStatus.BAD_REQUEST);
        }
    }

    private void ensurePhysicalFolderExists(Equipe equipe, Folder parent, String folderName) {
        Path targetPath = buildPhysicalPath(equipe, parent, folderName);
        try {
            Files.createDirectories(targetPath);
        } catch (IOException ex) {
            throw new BusinessException("Nao foi possivel criar pasta fisica: " + ex.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private void ensureTeamBasePathExists(Equipe equipe) {
        Path basePath = getNormalizedTeamBasePath(equipe);
        try {
            Files.createDirectories(basePath);
        } catch (IOException ex) {
            throw new BusinessException("Nao foi possivel preparar caminho base da equipe: " + ex.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private void movePhysicalFolder(Folder folder, Folder destinationParent, String destinationName) {
        Path sourcePath = buildPhysicalPath(folder.getEquipe(), folder.getParent(), folder.getNome());
        Path targetPath = buildPhysicalPath(folder.getEquipe(), destinationParent, destinationName);

        if (sourcePath.equals(targetPath)) {
            return;
        }

        try {
            Files.createDirectories(targetPath.getParent());
            Files.move(sourcePath, targetPath);
        } catch (IOException ex) {
            throw new BusinessException("Nao foi possivel mover pasta fisica: " + ex.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private Path buildPhysicalPath(Equipe equipe, Folder parent, String folderName) {
        Path basePath = getNormalizedTeamBasePath(equipe);
        Path resolved = basePath;

        ArrayDeque<String> segments = new ArrayDeque<>();
        Folder current = parent;
        while (current != null && !Boolean.TRUE.equals(current.getIsRoot())) {
            segments.push(current.getNome());
            current = current.getParent();
        }

        while (!segments.isEmpty()) {
            resolved = resolved.resolve(segments.pop());
        }

        resolved = resolved.resolve(folderName).normalize().toAbsolutePath();
        if (!resolved.startsWith(basePath)) {
            throw new BusinessException("Nome da pasta gera caminho invalido", HttpStatus.BAD_REQUEST);
        }

        return resolved;
    }

    private Path getNormalizedTeamBasePath(Equipe equipe) {
        if (equipe.getCaminhoBase() == null || equipe.getCaminhoBase().isBlank()) {
            throw new BusinessException("Equipe nao possui caminho base configurado", HttpStatus.BAD_REQUEST);
        }

        return getNormalizedAbsolutePath(equipe.getCaminhoBase(), "Caminho base da equipe e invalido");
    }

    private Path getNormalizedAbsolutePath(String rawPath, String invalidMessage) {
        try {
            return Paths.get(rawPath).normalize().toAbsolutePath();
        } catch (InvalidPathException ex) {
            throw new BusinessException(invalidMessage + ": " + ex.getMessage(), HttpStatus.BAD_REQUEST);
        }
    }

    private FolderResponseDTO toResponse(Folder folder) {
        return FolderResponseDTO.builder()
                .id(folder.getId())
                .nome(folder.getNome())
                .parentId(folder.getParent() != null ? folder.getParent().getId() : null)
                .equipeId(folder.getEquipe().getId())
                .isRoot(folder.getIsRoot())
                .deleted(folder.getDeleted())
                .dataCriacao(folder.getDataCriacao())
                .build();
    }

    private ArquivoResponseDTO toArquivoResponse(Arquivo arquivo) {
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

    private void sortTree(FolderTreeNodeDTO rootNode) {
        if (rootNode == null) {
            return;
        }

        rootNode.getSubfolders().sort(Comparator.comparing(FolderTreeNodeDTO::getNome));
        rootNode.getArquivos().sort(Comparator.comparing(ArquivoResponseDTO::getNome));

        for (FolderTreeNodeDTO child : rootNode.getSubfolders()) {
            sortTree(child);
        }
    }
}
