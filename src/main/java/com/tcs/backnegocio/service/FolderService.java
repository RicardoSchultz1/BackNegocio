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
import java.nio.file.StandardOpenOption;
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
        Equipe equipe = resolveEquipeByTeamPath(dto.getCaminhoEquipe());
        Folder parent = dto.getParentPath() == null || dto.getParentPath().isBlank()
                ? ensureRootFolderInternal(equipe.getId())
                : resolveFolderByPath(dto.getParentPath());

        if (!parent.getEquipe().getId().equals(equipe.getId())) {
            throw new BusinessException("Provided parentPath does not belong to the provided team path", HttpStatus.BAD_REQUEST);
        }

        Integer equipeId = equipe.getId();
        Integer parentId = parent != null ? parent.getId() : null;

        if (folderRepository.existsActiveByNameAndParentAndEquipe(dto.getNome(), parentId, equipeId)) {
            throw new BusinessException("Folder name already exists in this parent", HttpStatus.CONFLICT);
        }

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

        Path rootPath = buildFolderPath(equipe, null, rootName);
        createDirectories(rootPath);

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

    public FolderResponseDTO findByPath(String path) {
        return toResponse(resolveFolderByPath(path));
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

    public FolderTreeNodeDTO findTreeByPath(String path) {
        Folder folder = resolveFolderByPath(path);

        List<FolderFlatProjection> folders = folderRepository.findActiveTree(folder.getId());
        if (folders.isEmpty()) {
            throw new ResourceNotFoundException("Folder tree not found for path: " + path);
        }

        List<Arquivo> arquivos = arquivoRepository.findAllActiveInFolderTree(folder.getId());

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
                if (node.getId().equals(folder.getId())) {
                    rootNode = node;
                }
                continue;
            }

            FolderTreeNodeDTO parent = nodeById.get(node.getParentId());
            if (parent != null) {
                parent.getSubfolders().add(node);
            }

            if (node.getId().equals(folder.getId())) {
                rootNode = node;
            }
        }

        if (rootNode == null) {
            rootNode = nodeById.get(folder.getId());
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
            String encodedPath = normalizedPath.replace(" ", "%20");
            String url = folderListUrl + "?parent_path=" + encodedPath;

            var response = restTemplate.getForEntity(url, ExternalFolderListResponseDTO.class);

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

        Path sourcePath = buildFolderPath(folder.getEquipe(), folder.getParent(), folder.getNome());
        Path trashPath = getFolderTrashPath(folder);

        try {
            createDirectories(trashPath.getParent());
            Files.move(sourcePath, trashPath);
            Path metadataPath = getFolderTrashMetadataPath(folder);
            createDirectories(metadataPath.getParent());
            Files.writeString(metadataPath, sourcePath.toString(), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        } catch (IOException ex) {
            throw new BusinessException("Nao foi possivel excluir a pasta no disco: " + ex.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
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

        Path trashMetadataPath = getFolderTrashMetadataPath(folder);
        if (!Files.exists(trashMetadataPath)) {
            throw new BusinessException("Folder is not deleted");
        }

        try {
            String originalPath = Files.readString(trashMetadataPath).trim();
            Path trashPath = getFolderTrashPath(folder);
            createDirectories(Paths.get(originalPath).getParent());
            Files.move(trashPath, Paths.get(originalPath));
            Files.deleteIfExists(trashMetadataPath);
            cleanupEmptyParents(trashPath.getParent());
        } catch (IOException ex) {
            throw new BusinessException("Nao foi possivel restaurar a pasta no disco: " + ex.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }

        folderRepository.markSubtreeDeleted(id, false);
        arquivoRepository.markDeletedByFolderSubtree(id, false);
    }

    @Transactional
    public FolderResponseDTO move(FolderMoveDTO dto) {
        Folder folder = resolveFolderByPath(dto.getFolderPath());
        Folder newParent = resolveFolderByPath(dto.getNewParentPath());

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

    private Folder getActiveFolderOrThrow(Integer id) {
        Folder folder = folderRepository.findByIdAndDeletedFalse(id)
                .orElseThrow(() -> new ResourceNotFoundException("Active folder not found with id: " + id));
        equipeAccessService.validateCurrentUserAccess(folder.getEquipe().getId());
        return folder;
    }

    public FolderResponseDTO updateByPath(FolderUpdateDTO dto) {
        Folder folder = resolveFolderByPath(dto.getPath());
        return update(folder.getId(), FolderUpdateDTO.builder().nome(dto.getNome()).build());
    }

    public void softDeleteByPath(String path) {
        Folder folder = resolveFolderByPath(path);
        softDelete(folder.getId());
    }

    public void restoreByPath(String path) {
        Folder folder = resolveFolderByPath(path);
        restore(folder.getId());
    }

    private Equipe resolveEquipeByTeamPath(String teamPath) {
        Path normalizedTeamPath = getNormalizedAbsolutePath(teamPath, "Caminho da equipe informado e invalido");
        List<Integer> accessibleEquipeIds = equipeAccessService.getAccessibleEquipeIdsForCurrentUser();

        for (Equipe equipe : equipeRepository.findAllById(accessibleEquipeIds)) {
            if (equipe.getCaminhoBase() == null || equipe.getCaminhoBase().isBlank()) {
                continue;
            }
            Path equipePath = getNormalizedTeamBasePath(equipe);
            if (isSameOrChildPath(normalizedTeamPath, equipePath) && equipePath.equals(normalizedTeamPath)) {
                return equipe;
            }
        }

        throw new BusinessException("Caminho da equipe informado nao pertence a uma equipe acessivel", HttpStatus.FORBIDDEN);
    }

    private Folder resolveFolderByPath(String rawPath) {
        String normalizedPath = resolveAuthorizedPath(rawPath);
        List<Integer> accessibleEquipeIds = equipeAccessService.getAccessibleEquipeIdsForCurrentUser();

        for (Equipe equipe : equipeRepository.findAllById(accessibleEquipeIds)) {
            if (equipe.getCaminhoBase() == null || equipe.getCaminhoBase().isBlank()) {
                continue;
            }
            Path teamBase = getNormalizedTeamBasePath(equipe);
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

            // Backward compatibility: for legacy data, root folder name may still be part of the first segment.
            boolean firstSegment = true;
            for (Path segment : relative) {
                String segmentName = segment.toString();
                if (firstSegment && segmentName.equalsIgnoreCase(root.getNome())) {
                    firstSegment = false;
                    continue;
                }
                firstSegment = false;

                Folder next = folderRepository.findByParentIdAndDeletedFalse(current.getId())
                        .stream()
                        .filter(child -> child.getNome().equalsIgnoreCase(segmentName))
                        .findFirst()
                        .orElseThrow(() -> new ResourceNotFoundException("Folder not found with path: " + rawPath));
                current = next;
            }

            return current;
        }

        throw new ResourceNotFoundException("Folder not found with path: " + rawPath);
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
        createDirectories(targetPath);
    }

    private void ensureTeamBasePathExists(Equipe equipe) {
        Path basePath = getNormalizedTeamBasePath(equipe);
        createDirectories(basePath);
    }

    private void createDirectories(Path path) {
        try {
            Files.createDirectories(path);
        } catch (IOException ex) {
            throw new BusinessException("Nao foi possivel preparar diretorio: " + ex.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private void movePhysicalFolder(Folder folder, Folder destinationParent, String destinationName) {
        Path sourcePath = buildPhysicalPath(folder.getEquipe(), folder.getParent(), folder.getNome());
        Path targetPath = buildPhysicalPath(folder.getEquipe(), destinationParent, destinationName);

        if (sourcePath.equals(targetPath)) {
            return;
        }

        try {
            createDirectories(targetPath.getParent());
            Files.move(sourcePath, targetPath);
        } catch (IOException ex) {
            throw new BusinessException("Nao foi possivel mover pasta fisica: " + ex.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private Path buildFolderPath(Equipe equipe, Folder parent, String folderName) {
        return buildPhysicalPath(equipe, parent, folderName);
    }

    private Path getFolderTrashRoot(Equipe equipe) {
        Path basePath = getNormalizedTeamBasePath(equipe);
        return basePath.resolve(".backnegocio-trash/folders").normalize().toAbsolutePath();
    }

    private Path getFolderTrashPath(Folder folder) {
        return getFolderTrashRoot(folder.getEquipe()).resolve(String.valueOf(folder.getId())).resolve(folder.getNome());
    }

    private Path getFolderTrashMetadataPath(Folder folder) {
        return getFolderTrashRoot(folder.getEquipe()).resolve(String.valueOf(folder.getId())).resolve("metadata.txt");
    }

    private Path buildPhysicalPath(Equipe equipe, Folder parent, String folderName) {
        Path basePath = getNormalizedTeamBasePath(equipe);
        if (parent == null) {
            return basePath;
        }

        Path resolved = buildPhysicalPath(equipe, parent.getParent(), parent.getNome()).resolve(folderName).normalize().toAbsolutePath();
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

    private boolean isSameOrChildPath(Path candidate, Path base) {
        Path normalizedCandidate = candidate.normalize().toAbsolutePath();
        Path normalizedBase = base.normalize().toAbsolutePath();

        return normalizedCandidate.equals(normalizedBase) || normalizedCandidate.startsWith(normalizedBase);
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
            throw new BusinessException("Nao foi possivel limpar diretorios vazios: " + ex.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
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
