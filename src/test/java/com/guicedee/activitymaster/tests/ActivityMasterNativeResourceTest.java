package com.guicedee.activitymaster.tests;

import com.guicedee.activitymaster.fsdm.EnterpriseService;
import com.guicedee.activitymaster.fsdm.db.FsdmSchema;
import com.guicedee.persistence.implementations.PersistenceDescriptorParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActivityMasterNativeResourceTest {
    @Test
    void nativeImageRegistersTheDescriptorFromItsOwningModule() throws Exception {
        Module activityMaster = EnterpriseService.class.getModule();
        String descriptor = readResource(activityMaster, "META-INF/persistence.xml");
        String metadata = readResource(
                        activityMaster,
                        "META-INF/native-image/com.activity-master/activity-master/reachability-metadata.json")
                .replaceAll("\\s+", "");

        assertTrue(descriptor.contains("name=\"ActivityMaster\""));
        assertTrue(descriptor.contains("org.hibernate.reactive.provider.ReactivePersistenceProvider"));
        assertTrue(metadata.contains("\"module\":\"" + activityMaster.getName() + "\""));
        assertTrue(metadata.contains("\"glob\":\"META-INF/persistence.xml\""));
    }

    @Test
    void nativeImageCanLoadTheSuppliedCacheConfiguration() throws Exception {
        Module owner = EnterpriseService.class.getModule();
        assertTrue(readResource(owner, "ehcache.xml").contains("http://www.ehcache.org/v3"));
        String metadata = readResource(owner,
                "META-INF/native-image/com.activity-master/activity-master/reachability-metadata.json")
                .replaceAll("\\s+", "");
        assertTrue(metadata.contains("\"module\":\"" + owner.getName() + "\",\"glob\":\"ehcache.xml\""));
    }

    @Test
    void nativeImageIncludesTheOrderedDatabaseScripts() throws Exception {
        Module owner = FsdmSchema.class.getModule();
        String metadata = readResource(owner,
                "META-INF/native-image/com.activity-master/activity-master/reachability-metadata.json")
                .replaceAll("\\s+", "");
        assertTrue(metadata.contains("\"module\":\"" + owner.getName() + "\",\"glob\":\"db/*.sql\""));
        for (String script : FsdmSchema.orderedScripts()) {
            assertTrue(!FsdmSchema.read(script).isBlank(), script);
        }
    }

    @Test
    void productionDescriptorUsesTheStreamingParser(@TempDir Path directory) throws Exception {
        Path descriptor = directory.resolve("persistence.xml");
        Files.writeString(descriptor, readResource(EnterpriseService.class.getModule(), "META-INF/persistence.xml"));
        var units = PersistenceDescriptorParser.parse(List.of(descriptor.toUri().toURL()), ignored -> {
            throw new AssertionError("ActivityMaster persistence.xml requires the Hibernate XML fallback");
        });
        var unit = units.get("ActivityMaster");
        assertNotNull(unit);
        assertTrue(unit.getManagedClassNames().contains("com.guicedee.activitymaster.fsdm.transactions.Transaction"));
    }

    private static String readResource(Module module, String name) throws Exception {
        try (var resource = module.getResourceAsStream(name)) {
            assertNotNull(resource, name);
            return new String(resource.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
