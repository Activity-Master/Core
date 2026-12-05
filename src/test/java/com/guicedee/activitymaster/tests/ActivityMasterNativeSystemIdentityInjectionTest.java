package com.guicedee.activitymaster.tests;

import com.google.inject.gee.InjectionPoint;
import com.guicedee.activitymaster.fsdm.EnterpriseService;
import com.guicedee.activitymaster.fsdm.client.services.ISystemsService;
import com.guicedee.activitymaster.fsdm.client.services.systems.IMasterSystem;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ActivityMasterNativeSystemIdentityInjectionTest {
    private static final List<String> SYSTEM_TYPES = List.of(
            "com.guicedee.activitymaster.fsdm.systems.SystemsSystem", "com.guicedee.activitymaster.fsdm.systems.TimeSystem");
    private static final String METADATA = "META-INF/native-image/com.activity-master/activity-master/"
            + "system-identity-injection/reachability-metadata.json";

    @Test
    void registersDeclaredSystemServiceFieldsForIdentityCreationAndTimeUpdates() throws Exception {
        Module owner = EnterpriseService.class.getModule();
        var providers = ServiceLoader.load(IMasterSystem.class).stream()
                .map(ServiceLoader.Provider::type)
                .filter(type -> type.getModule() == owner && SYSTEM_TYPES.contains(type.getName()))
                .sorted(Comparator.comparing(Class::getName))
                .toList();
        assertEquals(SYSTEM_TYPES, providers.stream().map(Class::getName).toList());
        var entries = new ArrayList<String>();
        for (var type : providers) {
            assertEquals(
                    type.getDeclaredConstructor(),
                    InjectionPoint.forConstructorOf(type).getMember());

            // MasterDefaultSystem also declares systemsService. Guice injects the child field separately.
            var fields = InjectionPoint.forInstanceMethodsAndFields(type).stream()
                    .map(InjectionPoint::getMember)
                    .filter(member -> member.getDeclaringClass() == type)
                    .toList();
            Field childField = type.getDeclaredField("systemsService");
            assertEquals(List.of(childField), fields);
            assertEquals(ISystemsService.class, childField.getType());
            entries.add("{\"type\":\"" + type.getName() + "\",\"methods\":[{\"name\":\"<init>\",\"parameterTypes\":[]}],"
                    + "\"fields\":[{\"name\":\"" + childField.getName() + "\"}]}");
        }

        try (var resource = owner.getResourceAsStream(METADATA)) {
            assertNotNull(resource, METADATA);
            var actual = new String(resource.readAllBytes(), StandardCharsets.UTF_8).replaceAll("\\s+", "");
            var expected = "{\"reflection\":[" + String.join(",", entries) + "]}";
            assertEquals(expected, actual);
        }
    }
}
