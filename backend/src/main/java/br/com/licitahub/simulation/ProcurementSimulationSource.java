package br.com.licitahub.simulation;

import java.math.BigDecimal;
import java.util.List;

public interface ProcurementSimulationSource {
    Seed loadForSimulation(String procurementId);

    record Seed(String procurementId, String controlNumber, String title, String procedure,
                String object, String requirements, List<Item> items) { }
    record Item(String lot, String name, BigDecimal quantity, BigDecimal estimatedUnitValue) { }
}
