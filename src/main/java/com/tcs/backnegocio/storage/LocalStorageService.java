package com.tcs.backnegocio.storage;

import com.tcs.backnegocio.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@Service
public class LocalStorageService {

    /**
     * Saves the given file to the specified absolute destination path.
     * Parent directories are created if they do not exist.
     * The destination path must be an absolute, normalized path with no traversal segments.
     *
     * @param file            multipart file to save
     * @param destinationPath absolute path (including filename) where the file will be stored
     * @return the normalized absolute path string of the saved file
     */
    public String save(MultipartFile file, String destinationPath) {
        if (destinationPath == null || destinationPath.isBlank()) {
            throw new BusinessException("Destination path is required", HttpStatus.BAD_REQUEST);
        }

        Path requested = Paths.get(destinationPath).normalize().toAbsolutePath();
        Path target = resolveTargetPath(file, destinationPath, requested);

        try {
            Files.createDirectories(target.getParent());
            Files.write(target, file.getBytes());
        } catch (IOException ex) {
            throw new BusinessException("Failed to save file to disk: " + ex.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }

        return target.toString();
    }

    private Path resolveTargetPath(MultipartFile file, String rawDestinationPath, Path requestedPath) {
        String originalName = file.getOriginalFilename();
        if (originalName == null || originalName.isBlank()) {
            throw new BusinessException("File name is required", HttpStatus.BAD_REQUEST);
        }

        boolean endsWithSeparator = rawDestinationPath.endsWith("\\") || rawDestinationPath.endsWith("/");
        boolean existingDirectory = Files.exists(requestedPath) && Files.isDirectory(requestedPath);

        if (endsWithSeparator || existingDirectory) {
            return requestedPath.resolve(Paths.get(originalName).getFileName().toString());
        }

        return requestedPath;
    }

    /**
     * Reads and returns the bytes of the file at the given path.
     *
     * @param path absolute path of the file to read
     * @return file bytes
     */
    public byte[] load(String path) {
        if (path == null || path.isBlank()) {
            throw new BusinessException("File path is required", HttpStatus.BAD_REQUEST);
        }

        Path target = Paths.get(path).normalize().toAbsolutePath();

        if (!Files.exists(target)) {
            throw new BusinessException("File not found on disk: " + target, HttpStatus.NOT_FOUND);
        }

        try {
            return Files.readAllBytes(target);
        } catch (IOException ex) {
            throw new BusinessException("Failed to read file from disk: " + ex.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }
}
