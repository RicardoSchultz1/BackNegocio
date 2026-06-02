package com.tcs.backnegocio.dto.folder;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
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

    private String path;

    @JsonProperty("pastas")
    private List<PathNameItemDTO> pastas;

    @JsonProperty("arquivos")
    private List<PathNameItemDTO> arquivos;

    @JsonProperty("quantidade_pastas")
    private Integer quantidadePastas;

    @JsonProperty("quantidade_arquivos")
    private Integer quantidadeArquivos;
}
