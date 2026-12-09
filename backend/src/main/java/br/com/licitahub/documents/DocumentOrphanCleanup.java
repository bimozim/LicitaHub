package br.com.licitahub.documents;

import java.io.IOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.UUID;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class DocumentOrphanCleanup {
    private static final org.slf4j.Logger LOG=LoggerFactory.getLogger(DocumentOrphanCleanup.class);
    private final JdbcClient db;private final DocumentFileStorage storage;
    DocumentOrphanCleanup(JdbcClient db,DocumentFileStorage storage){this.db=db;this.storage=storage;}
    @Scheduled(cron="${licitahub.documents.orphan-cleanup-cron:0 25 3 * * *}")
    void cleanup(){
        var referenced=new HashSet<>(db.sql("SELECT storage_key FROM workspace_document_versions").query(UUID.class).list());
        try{int removed=storage.removeOrphans(referenced,Instant.now().minus(24,ChronoUnit.HOURS));if(removed>0)LOG.info("Removed {} unreferenced document storage objects",removed);}
        catch(IOException failure){LOG.warn("Document orphan cleanup failed; storage details omitted");}
    }
}
