package com.guicedee.activitymaster.tests;

import com.guicedee.activitymaster.fsdm.EnterpriseService;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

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

    private static String readResource(Module module, String name) throws Exception {
        try (var resource = module.getResourceAsStream(name)) {
            assertNotNull(resource, name);
            return new String(resource.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
