package com.smartportal.util;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Set;
import java.util.UUID;

/**
 * Centralized, path-traversal-safe file upload helper.
 * BUG-06 FIX: Stored filenames are now UUIDs — never the original filename.
 */
@Component
public class FileUploadHelper {

    @Value("${app.upload.dir}")
    private String uploadDir;

    public static final Set<String> ALLOWED_IMAGE_TYPES = Set.of(
            "image/jpeg", "image/png", "image/gif", "image/webp");

    public static final Set<String> ALLOWED_DOC_TYPES = Set.of(
            "image/jpeg", "image/png", "image/gif", "image/webp",
            "application/pdf",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "text/plain");

    public String save(MultipartFile file, Set<String> allowedTypes) throws IOException {
        if (file == null || file.isEmpty()) return null;

        String contentType = file.getContentType();
        if (contentType == null || !allowedTypes.contains(contentType)) {
            throw new IllegalArgumentException(
                    "File type not allowed. Allowed types: " + allowedTypes);
        }

        // BUG-06 FIX: Use UUID filename — never the original name
        // Extract only the extension from the original filename (safe subset)
        String raw = file.getOriginalFilename();
        String ext = "";
        if (raw != null && raw.contains(".")) {
            String candidate = raw.substring(raw.lastIndexOf('.')).toLowerCase();
            // Allow only safe extension characters
            if (candidate.matches("\\.[a-z0-9]+")) {
                ext = candidate;
            }
        }
        String fileName = UUID.randomUUID().toString() + ext;

        Path uploadPath = Paths.get(uploadDir).toAbsolutePath().normalize();
        Files.createDirectories(uploadPath);
        Path target = uploadPath.resolve(fileName).normalize();

        if (!target.startsWith(uploadPath)) {
            throw new IllegalArgumentException("Upload path escapes upload directory");
        }

        file.transferTo(target);
        return fileName;
    }

    public String saveImage(MultipartFile file) throws IOException {
        return save(file, ALLOWED_IMAGE_TYPES);
    }

    public String saveDocument(MultipartFile file) throws IOException {
        return save(file, ALLOWED_DOC_TYPES);
    }
}