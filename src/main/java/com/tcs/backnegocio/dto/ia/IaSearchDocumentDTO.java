package com.tcs.backnegocio.dto.ia;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class IaSearchDocumentDTO {
    @JsonProperty("document_id")
    private String documentId;

    @JsonProperty("chunk_index")
    private Integer chunkIndex;

    @JsonProperty("page_number")
    private Integer pageNumber;

    @JsonProperty("similarity")
    private Double similarity;

    @JsonProperty("chunk_text")
    private String chunkText;

    @JsonProperty("arquivo_nome")
    private String arquivoNome;

    @JsonProperty("arquivo_path")
    private String arquivoPath;

    @JsonProperty("max_similarity")
    private Double maxSimilarity;

    @JsonProperty("avg_similarity")
    private Double avgSimilarity;

    @JsonProperty("chunk_count")
    private Integer chunkCount;

    @JsonProperty("download_url")
    private String downloadUrl;

}
