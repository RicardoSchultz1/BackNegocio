package com.tcs.backnegocio.dto.ia;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

@Data
public class IaAskChunksInputDTO {

    private String question;

    @JsonAlias({"document_id", "documentId"})
    private Integer documentId;

    @JsonProperty("file_path")
    @JsonAlias({"filePath"})
    private String filePath;

    @JsonProperty("top_k")
    @JsonAlias({"topK"})
    private Integer topK;
}
