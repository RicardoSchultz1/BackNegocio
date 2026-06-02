package com.tcs.backnegocio.dto.arquivo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ArquivoUploadResponseDTO {

    private String nome;
    private String path;
    private Long tamanho;
    private String tipo;
    private String caminhoBase;
}
