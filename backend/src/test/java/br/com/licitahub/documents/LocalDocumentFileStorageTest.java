package br.com.licitahub.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.io.ByteArrayInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.io.TempDir;

class LocalDocumentFileStorageTest {
    @TempDir Path temporaryDirectory;

    @Test
    void removesTemporaryFileWhenPrivateStorageCannotBeCreated() throws Exception {
        Path blocked = Files.createFile(temporaryDirectory.resolve("not-a-directory"));
        LocalDocumentFileStorage storage = new LocalDocumentFileStorage(blocked.toString(), 10_485_760);

        assertThatThrownBy(() -> storage.store(new InputStream() {
            @Override public int read() throws IOException { return -1; }
        }, "fixture.pdf", "application/pdf")).isInstanceOf(IOException.class);

        try (var files = Files.list(temporaryDirectory)) {
            assertThat(files.count()).isEqualTo(1);
        }
        assertThat(Files.isRegularFile(blocked)).isTrue();
    }

    @Test
    void storesFilesWithOwnerOnlyPermissionsOnPosixFileSystems() throws Exception {
        Assumptions.assumeTrue(Files.getFileStore(temporaryDirectory).supportsFileAttributeView("posix"));
        LocalDocumentFileStorage storage = new LocalDocumentFileStorage(
                temporaryDirectory.resolve("private-documents").toString(), 10_485_760);

        var stored = storage.store(new ByteArrayInputStream("%PDF-1.7\nfixture".getBytes(java.nio.charset.StandardCharsets.US_ASCII)),
                "private.pdf", "application/pdf");
        Path quarantine = temporaryDirectory.resolve("private-documents/quarantine");
        Path file = quarantine.resolve(stored.key().toString());

        assertThat(Files.getPosixFilePermissions(quarantine))
                .containsExactlyInAnyOrder(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE,
                        PosixFilePermission.OWNER_EXECUTE);
        assertThat(Files.getPosixFilePermissions(file))
                .containsExactlyInAnyOrder(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE);
    }

    @Test
    void rejectsSymbolicLinkAsTheQuarantineDirectory() throws Exception {
        Path external = Files.createDirectory(temporaryDirectory.resolve("external"));
        Path link = temporaryDirectory.resolve("private-documents");
        try {
            Files.createSymbolicLink(link, external);
        } catch (UnsupportedOperationException | IOException unavailable) {
            Assumptions.abort("Symbolic links are unavailable on this test filesystem");
        }
        LocalDocumentFileStorage storage = new LocalDocumentFileStorage(link.toString(), 10_485_760);

        assertThatThrownBy(() -> storage.store(new ByteArrayInputStream("%PDF-1.7".getBytes()),
                "private.pdf", "application/pdf")).isInstanceOf(IOException.class);
        try (var files = Files.list(external)) {
            assertThat(files).isEmpty();
        }
    }
}
