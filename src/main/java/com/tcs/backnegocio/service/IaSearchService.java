package com.tcs.backnegocio.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tcs.backnegocio.config.IaSearchProperties;
import com.tcs.backnegocio.dto.ia.IaAskChunksInputDTO;
import com.tcs.backnegocio.dto.ia.IaSearchRequestDTO;
import com.tcs.backnegocio.dto.ia.IaSearchDocumentDTO;
import com.tcs.backnegocio.dto.ia.IaSearchResponseDTO;
import com.tcs.backnegocio.entity.Equipe;
import com.tcs.backnegocio.exception.BusinessException;
import com.tcs.backnegocio.repository.EquipeRepository;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import com.tcs.backnegocio.service.EquipeAccessService;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.nio.file.Path;
import java.nio.file.Paths;

@Service
public class IaSearchService {

    private final RestTemplate restTemplate = new RestTemplate();
    private final IaSearchProperties iaSearchProperties;
        private final EquipeRepository equipeRepository;
        private final EquipeAccessService equipeAccessService;
    private final ObjectMapper objectMapper;

    public IaSearchService(
            IaSearchProperties iaSearchProperties,
                        EquipeRepository equipeRepository,
                        EquipeAccessService equipeAccessService,
            ObjectMapper objectMapper
    ) {
        this.iaSearchProperties = iaSearchProperties;
                this.equipeRepository = equipeRepository;
                this.equipeAccessService = equipeAccessService;
        this.objectMapper = objectMapper;
    }

    public IaSearchResponseDTO search(IaSearchRequestDTO request) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);

            HttpEntity<IaSearchRequestDTO> entity = new HttpEntity<>(request, headers);

            var response = restTemplate.postForEntity(
                    iaSearchProperties.searchUrlOrDefault(),
                    entity,
                    IaSearchResponseDTO.class
            );

            if (response.getBody() == null) {
                throw new BusinessException(
                        "IA search returned empty response",
                        HttpStatus.BAD_GATEWAY
                );
            }

                        return enforceAuthorizedPaths(response.getBody());

        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(
                    "Failed to search IA: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY
            );
        }
    }

    public IaSearchResponseDTO askChunks(IaAskChunksInputDTO request) {
        try {

            if (request.getQuestion() == null || request.getQuestion().isBlank()) {
                throw new BusinessException(
                        "Question is required",
                        HttpStatus.BAD_REQUEST
                );
            }

                        String normalizedFilePath = null;
                        if (request.getFilePath() != null && !request.getFilePath().isBlank()) {
                                normalizedFilePath = resolveAuthorizedPath(request.getFilePath());
                        }

                        Map<String, Object> iaRequest = new java.util.HashMap<>();
                        iaRequest.put("question", request.getQuestion());
                        if (normalizedFilePath != null) {
                                iaRequest.put("file_path", normalizedFilePath);
                        }
                        if (request.getTopK() != null) {
                                iaRequest.put("top_k", request.getTopK());
                        }

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);

                        HttpEntity<Map<String, Object>> entity =
                    new HttpEntity<>(iaRequest, headers);

            var response = restTemplate.postForEntity(
                    iaSearchProperties.askChunksUrlOrDefault(),
                    entity,
                    String.class
            );

            return parseAskChunksResponse(response.getBody());

        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(
                    "Failed to ask IA with chunks: " + ex.getMessage(),
                    HttpStatus.BAD_GATEWAY
            );
        }
    }

    private IaSearchResponseDTO parseAskChunksResponse(String responseBody)
            throws JsonProcessingException {

        if (responseBody == null || responseBody.isBlank()) {
            throw new BusinessException(
                    "IA search returned empty response",
                    HttpStatus.BAD_GATEWAY
            );
        }

        JsonNode root = objectMapper.readTree(responseBody);

                IaSearchResponseDTO normalizedResponse = new IaSearchResponseDTO();

                if (root.has("answer")) {
                        normalizedResponse.setAnswer(root.get("answer").asText(null));
                }

                if (root.has("sources") && root.get("sources").isArray()) {
                        List<IaSearchDocumentDTO> sources = objectMapper.convertValue(
                                        root.get("sources"),
                                        new TypeReference<>() {}
                        );
                        normalizedResponse.setSources(sources == null ? Collections.emptyList() : sources);
                        return enforceAuthorizedPaths(normalizedResponse);
                }

        List<IaSearchDocumentDTO> documents;

        if (root.isArray()) {

            documents = objectMapper.convertValue(
                    root,
                    new TypeReference<>() {}
            );

        } else if (root.has("documents")
                && root.get("documents").isArray()) {

            documents = objectMapper.convertValue(
                    root.get("documents"),
                    new TypeReference<>() {}
            );

        } else if (root.has("data")
                && root.get("data").has("documents")
                && root.get("data").get("documents").isArray()) {

            documents = objectMapper.convertValue(
                    root.get("data").get("documents"),
                    new TypeReference<>() {}
            );

        } else {

            String preview = responseBody.length() > 300
                    ? responseBody.substring(0, 300) + "..."
                    : responseBody;

            throw new BusinessException(
                    "Unexpected IA response format for /ask/chunks: " + preview,
                    HttpStatus.BAD_GATEWAY
            );
        }

        normalizedResponse.setDocuments(
                documents == null
                        ? Collections.emptyList()
                        : documents
        );

                return enforceAuthorizedPaths(normalizedResponse);
    }

        private IaSearchResponseDTO enforceAuthorizedPaths(IaSearchResponseDTO response) {
                List<IaSearchDocumentDTO> allSources = response.getSources();
                List<IaSearchDocumentDTO> allDocs = response.getDocuments();

                List<IaSearchDocumentDTO> blockedSources = collectBlocked(allSources);
                List<IaSearchDocumentDTO> blockedDocs = collectBlocked(allDocs);

                response.setSources(filterAuthorizedDocs(allSources));
                response.setDocuments(filterAuthorizedDocs(allDocs));

                boolean noSources = response.getSources() == null || response.getSources().isEmpty();
                boolean noDocs = response.getDocuments() == null || response.getDocuments().isEmpty();

                if (noSources && noDocs) {
                        List<IaSearchDocumentDTO> allBlocked = new java.util.ArrayList<>();
                        if (blockedSources != null) allBlocked.addAll(blockedSources);
                        if (blockedDocs != null) allBlocked.addAll(blockedDocs);

                        String ownerInfo = allBlocked.stream()
                                .map(doc -> findEquipeOwner(doc.getArquivoPath()))
                                .filter(Objects::nonNull)
                                .distinct()
                                .collect(java.util.stream.Collectors.joining(", "));

                        String message = "Voce nao possui acesso aos documentos relacionados a esta resposta.";
                        if (!ownerInfo.isBlank()) {
                                message += " Solicite acesso a equipe: " + ownerInfo + ".";
                        }
                        response.setAnswer(message);
                }

                return response;
        }

        private List<IaSearchDocumentDTO> collectBlocked(List<IaSearchDocumentDTO> docs) {
                if (docs == null || docs.isEmpty()) return Collections.emptyList();
                return docs.stream()
                        .filter(doc -> doc != null && doc.getArquivoPath() != null && !doc.getArquivoPath().isBlank())
                        .filter(doc -> !isPathAuthorized(doc.getArquivoPath()))
                        .toList();
        }

        private String findEquipeOwner(String rawPath) {
                if (rawPath == null || rawPath.isBlank()) return null;
                Path normalized = Paths.get(rawPath).normalize().toAbsolutePath();
                return equipeRepository.findAll().stream()
                        .filter(e -> e.getCaminhoBase() != null && !e.getCaminhoBase().isBlank())
                        .filter(e -> normalized.startsWith(Paths.get(e.getCaminhoBase()).normalize().toAbsolutePath()))
                        .map(Equipe::getNomeEmpresa)
                        .findFirst()
                        .orElse(null);
        }

        private List<IaSearchDocumentDTO> filterAuthorizedDocs(List<IaSearchDocumentDTO> docs) {
                if (docs == null || docs.isEmpty()) {
                        return docs;
                }
                return docs.stream()
                        .filter(doc -> doc != null)
                        .filter(doc -> doc.getArquivoPath() == null || doc.getArquivoPath().isBlank() || isPathAuthorized(doc.getArquivoPath()))
                        .toList();
        }

        private boolean isPathAuthorized(String rawPath) {
                Path normalized = Paths.get(rawPath).normalize().toAbsolutePath();
                List<Path> allowedBases = getAllowedBasePathsForCurrentUser();
                for (Path base : allowedBases) {
                        if (normalized.startsWith(base)) {
                                return true;
                        }
                }
                return false;
        }

        private List<Path> getAllowedBasePathsForCurrentUser() {
                List<Integer> accessibleEquipeIds = equipeAccessService.getAccessibleEquipeIdsForCurrentUser();
                List<Equipe> accessibleEquipes = equipeRepository.findAllById(accessibleEquipeIds);

                return accessibleEquipes.stream()
                                .map(Equipe::getCaminhoBase)
                                .filter(Objects::nonNull)
                                .filter(path -> !path.isBlank())
                                .map(path -> Paths.get(path).normalize().toAbsolutePath())
                                .toList();
        }

        private String resolveAuthorizedPath(String rawPath) {
                if (rawPath == null || rawPath.isBlank()) {
                        throw new BusinessException("File path is required", HttpStatus.BAD_REQUEST);
                }

                Path normalized = Paths.get(rawPath).normalize().toAbsolutePath();
                if (!isPathAuthorized(normalized.toString())) {
                        throw new BusinessException("File path is outside allowed directories for the current user", HttpStatus.FORBIDDEN);
                }

                return normalized.toString();
        }
}
