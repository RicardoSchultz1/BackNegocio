package com.tcs.backnegocio.controller;

import com.tcs.backnegocio.dto.arquivo.ArquivoDownloadDTO;
import com.tcs.backnegocio.dto.arquivo.ArquivoResponseDTO;
import com.tcs.backnegocio.dto.arquivo.ArquivoStatusUpdateRequestDTO;
import com.tcs.backnegocio.dto.arquivo.ArquivoUploadResponseDTO;
import com.tcs.backnegocio.service.ArquivoService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/arquivos")
@RequiredArgsConstructor
public class ArquivoController {

    private final ArquivoService arquivoService;

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ArquivoUploadResponseDTO> upload(@RequestParam("destinationPath") String destinationPath,
                                                           @RequestParam("file") MultipartFile file) {
        return ResponseEntity.status(HttpStatus.CREATED).body(arquivoService.upload(destinationPath, file));
    }

    @GetMapping("/by-path")
    public ResponseEntity<ArquivoResponseDTO> findByPath(@RequestParam("path") String path) {
        return ResponseEntity.ok(arquivoService.findByPath(path));
    }

    @GetMapping("/download")
    public ResponseEntity<byte[]> download(@RequestParam("path") String path) {
        ArquivoDownloadDTO arquivo = arquivoService.downloadByPath(path);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(arquivo.getTipo()));
        headers.setContentDisposition(ContentDisposition.attachment().filename(arquivo.getNome()).build());
        if (arquivo.getTamanho() != null) {
            headers.setContentLength(arquivo.getTamanho());
        }

        return ResponseEntity.ok()
                .headers(headers)
                .body(arquivo.getConteudo());
    }

    @GetMapping("/by-folder")
    public ResponseEntity<List<ArquivoResponseDTO>> findByFolder(@RequestParam("path") String path) {
        return ResponseEntity.ok(arquivoService.findByFolderPath(path));
    }

    @DeleteMapping("/by-path")
    public ResponseEntity<Void> delete(@RequestParam("path") String path) {
        arquivoService.softDeleteByPath(path);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/by-path/processar")
    public ResponseEntity<Void> processar(@RequestParam("path") String path) {
        arquivoService.enqueueForProcessing(path);
        return ResponseEntity.accepted().build();
    }

    @PostMapping("/restore/by-path")
    public ResponseEntity<Void> restore(@RequestParam("path") String path) {
        arquivoService.restoreByPath(path);
        return ResponseEntity.ok().build();
    }

    @PutMapping("/by-path/status")
    public ResponseEntity<ArquivoResponseDTO> updateStatus(@RequestParam("path") String path,
                                                           @RequestBody ArquivoStatusUpdateRequestDTO dto) {
        Integer requestedStatusId = dto != null ? dto.getStatusId() : null;
        return ResponseEntity.ok(arquivoService.updateStatus(path, requestedStatusId));
    }

}
