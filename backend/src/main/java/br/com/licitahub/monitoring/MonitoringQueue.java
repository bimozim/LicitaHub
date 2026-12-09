package br.com.licitahub.monitoring;

import java.util.UUID;

public interface MonitoringQueue {
    void procurementChanged(UUID procurementId, String revision);
}
