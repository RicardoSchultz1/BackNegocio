package com.tcs.backnegocio.dto.equipe;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EquipeUpdateDTO {

    @NotBlank
    private String nomeEmpresa;

    private String caminhoBase;
}
