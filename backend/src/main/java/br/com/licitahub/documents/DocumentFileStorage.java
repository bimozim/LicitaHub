package br.com.licitahub.documents;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

interface DocumentFileStorage {
    record Stored(UUID key, String fileName, String mediaType, long size, String sha256) { }
    Stored store(InputStream content, String originalName, String declaredType) throws IOException;
    byte[] read(UUID key) throws IOException;
    void delete(UUID key) throws IOException;
    int removeOrphans(Set<UUID> referenced,Instant olderThan) throws IOException;
}
