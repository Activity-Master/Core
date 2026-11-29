package com.guicedee.activitymaster.tests;

import com.google.inject.gee.InjectionPoint;
import com.guicedee.activitymaster.fsdm.EnterpriseService;
import com.guicedee.activitymaster.fsdm.client.services.ISystemsService;
import com.guicedee.activitymaster.fsdm.client.services.systems.IMasterSystem;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ActivityMasterNativeSystemIdentityInjectionTest {
    private static final String SYSTEMS_SYSTEM = "com.guicedee.activitymaster.fsdm.systems.SystemsSystem";
    private static final String METADATA = "META-INF/native-image/com.activity-master/activity-master/"
            + "system-identity-injection/reachability-metadata.json";

    @Test
    void registersOnlyTheDeclaredSystemsServiceFieldAndConstructorUsedForIdentityCreation() throws Exception {
        Module owner = EnterpriseService.class.getModule();
        var providers = ServiceLoader.load(IMasterSystem.class).stream()
                .map(ServiceLoader.Provider::type)
                .filter(type -> type.getModule() == owner && SYSTEMS_SYSTEM.equals(type.getName()))
                .toList();
        assertEquals(1, providers.size());
        var type = providers.getFirst();
        assertEquals(
                type.getDeclaredConstructor(),
                InjectionPoint.forConstructorOf(type).getMember());

        // MasterDefaultSystem also declares systemsService. The identity writer reads this child field.
        var fields = InjectionPoint.forInstanceMethodsAndFields(type).stream()
                .map(InjectionPoint::getMember)
                .filter(member -> member.getDeclaringClass() == type)
                .toList();
        Field childField = type.getDeclaredField("systemsService");
        assertEquals(List.of(childField), fields);
        assertEquals(ISystemsService.class, childField.getType());

        try (var resource = owner.getResourceAsStream(METADATA)) {
            assertNotNull(resource, METADATA);
            var actual = new String(resource.readAllBytes(), StandardCharsets.UTF_8).replaceAll("\\s+", "");
            var expected = "{\"reflection\":[{\"type\":\"" + type.getName()
                    + "\",\"methods\":[{\"name\":\"<init>\",\"parameterTypes\":[]}],"
                    + "\"fields\":[{\"name\":\"" + childField.getName() + "\"}]}]}";
            assertEquals(expected, actual);
        }
    }
}
