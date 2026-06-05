package com.tcs.backnegocio.dto.arquivo;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ArquivoStatusUpdateRequestDTO {

    @NotBlank
    private String path;

    private Integer statusId;
}
