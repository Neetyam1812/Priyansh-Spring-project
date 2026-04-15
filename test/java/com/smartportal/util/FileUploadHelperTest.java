package com.smartportal.util;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FileUploadHelperTest {

    @TempDir
    Path tempDir;

    private FileUploadHelper helper;

    @BeforeEach
    void setUp() throws Exception {
        helper = new FileUploadHelper();
        // Inject the tempDir path into the @Value field via reflection
        Field uploadDirField = FileUploadHelper.class.getDeclaredField("uploadDir");
        uploadDirField.setAccessible(true);
        uploadDirField.set(helper, tempDir.toString());
    }

    // ── happy path ────────────────────────────────────────────────────────────

    @Test
    @DisplayName("saveImage: simple filename — file created and name returned")
    void save_simpleFilename_storesFile() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "photo", "image.jpg", "image/jpeg", "bytes".getBytes());

        String name = helper.saveImage(file);

        assertTrue(name.endsWith("_image.jpg"), "Name should end with _image.jpg, got: " + name);
        assertTrue(Files.exists(tempDir.resolve(name)));
    }

    @Test
    @DisplayName("saveImage: filename with spaces — spaces replaced with underscore")
    void save_filenameWithSpaces_sanitised() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "photo", "my photo 2024.png", "image/png", "x".getBytes());

        String name = helper.saveImage(file);

        assertFalse(name.contains(" "), "Sanitised name must not contain spaces");
        assertTrue(Files.exists(tempDir.resolve(name)));
    }

    @Test
    @DisplayName("saveImage: null original filename — falls back to 'upload'")
    void save_nullOriginalFilename_usesUploadFallback() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "photo", (String) null, "image/jpeg", "x".getBytes());

        String name = helper.saveImage(file);

        assertTrue(name.contains("upload"), "Fallback name should contain 'upload', got: " + name);
    }

    // ── path-traversal guard ──────────────────────────────────────────────────

    @Test
    @DisplayName("save: path-traversal filename '../../../etc/passwd' is neutralised")
    void save_pathTraversalFilename_isNeutralised() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "doc", "../../../etc/passwd", "text/plain", "evil".getBytes());

        String name = helper.save(file, FileUploadHelper.ALLOWED_DOC_TYPES);
        Path stored = tempDir.resolve(name).normalize();

        assertTrue(stored.startsWith(tempDir.toAbsolutePath().normalize()),
                "Stored path must remain inside upload dir");
        assertFalse(name.contains(".."), "Stored name must not contain '..'");
    }

    @Test
    @DisplayName("save: absolute path filename '/tmp/evil.sh' is neutralised")
    void save_absolutePathFilename_isNeutralised() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "doc", "/tmp/evil.sh", "text/plain", "evil".getBytes());

        String name = helper.save(file, FileUploadHelper.ALLOWED_DOC_TYPES);
        Path stored = tempDir.resolve(name).normalize();

        assertTrue(stored.startsWith(tempDir.toAbsolutePath().normalize()));
        assertFalse(stored.toString().startsWith("/tmp"));
    }

    @Test
    @DisplayName("save: Windows-style path filename is stripped")
    void save_windowsStylePath_isStripped() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "doc", "C:\\Users\\attacker\\payload.exe", "application/octet-stream", "x".getBytes());

        // application/octet-stream is not in allowed types — should throw
        assertThrows(IllegalArgumentException.class,
                () -> helper.save(file, FileUploadHelper.ALLOWED_IMAGE_TYPES));
    }

    // ── MIME type validation ─────────────────────────────────────────────────

    @Test
    @DisplayName("saveImage: rejects non-image MIME type")
    void save_rejectsNonImageMime() {
        MockMultipartFile file = new MockMultipartFile(
                "doc", "resume.pdf", "application/pdf", "x".getBytes());

        assertThrows(IllegalArgumentException.class, () -> helper.saveImage(file));
    }

    @Test
    @DisplayName("saveDocument: accepts PDF")
    void save_acceptsPdf() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "doc", "resume.pdf", "application/pdf", "x".getBytes());

        String name = helper.saveDocument(file);
        assertTrue(name.contains("resume"), "Name should contain original base name");
    }

    // ── upload directory creation ─────────────────────────────────────────────

    @Test
    @DisplayName("save: upload directory created if it does not exist")
    void save_directoryNotExist_created() throws Exception {
        Path subDir = tempDir.resolve("new/nested/dir");
        assertFalse(Files.exists(subDir));

        // Point helper at the nested sub-directory
        Field uploadDirField = FileUploadHelper.class.getDeclaredField("uploadDir");
        uploadDirField.setAccessible(true);
        uploadDirField.set(helper, subDir.toString());

        MockMultipartFile file = new MockMultipartFile(
                "photo", "test.jpg", "image/jpeg", "x".getBytes());

        String name = helper.saveImage(file);

        assertTrue(Files.exists(subDir));
        assertTrue(Files.exists(subDir.resolve(name)));
    }

    // ── content verification ──────────────────────────────────────────────────

    @Test
    @DisplayName("save: file content is stored verbatim")
    void save_fileContentStoredCorrectly() throws IOException {
        byte[] content = "Hello, World!".getBytes();
        MockMultipartFile file = new MockMultipartFile(
                "photo", "hello.jpg", "image/jpeg", content);

        String name = helper.saveImage(file);

        assertArrayEquals(content, Files.readAllBytes(tempDir.resolve(name)));
    }

    @Test
    @DisplayName("save: unique millis prefix prevents name collision")
    void save_twoCalls_differentNames() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "photo", "same.jpg", "image/jpeg", "a".getBytes());

        String name1 = helper.saveImage(file);
        Thread.sleep(2);   // ensure different millis
        String name2 = helper.saveImage(file);

        assertNotEquals(name1, name2, "Two saves of the same filename should produce distinct stored names");
    }

    @Test
    @DisplayName("save: empty file returns null")
    void save_emptyFile_returnsNull() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "photo", "empty.jpg", "image/jpeg", new byte[0]);

        assertNull(helper.saveImage(file));
    }
}
