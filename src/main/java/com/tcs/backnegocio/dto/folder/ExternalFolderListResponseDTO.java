package com.tcs.backnegocio.dto.folder;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ExternalFolderListResponseDTO {

    @JsonAlias("parent_path")
    private String path;

    @JsonAlias("folders")
    @JsonProperty("pastas")
    private List<PathNameItemDTO> pastas;

    @JsonAlias("files")
    @JsonProperty("arquivos")
    private List<PathNameItemDTO> arquivos;

    @JsonProperty("quantidade_pastas")
    private Integer quantidadePastas;

    @JsonProperty("quantidade_arquivos")
    private Integer quantidadeArquivos;
}
