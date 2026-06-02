package com.tcs.backnegocio.dto.folder;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FolderContentDTO {

    private String path;
    private List<PathNameItemDTO> subpastas;
    private List<PathNameItemDTO> arquivos;
    private Integer quantidadePastas;
    private Integer quantidadeArquivos;
}
