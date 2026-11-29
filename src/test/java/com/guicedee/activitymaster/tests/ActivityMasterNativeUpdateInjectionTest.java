package com.guicedee.activitymaster.tests;

import com.google.inject.gee.InjectionPoint;
import com.guicedee.activitymaster.fsdm.EnterpriseService;
import com.guicedee.activitymaster.fsdm.client.services.systems.ISystemUpdate;
import com.guicedee.activitymaster.fsdm.client.services.systems.SortedUpdate;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.ServiceLoader;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ActivityMasterNativeUpdateInjectionTest {
    private static final String METADATA = "META-INF/native-image/com.activity-master/activity-master/"
            + "update-injection/reachability-metadata.json";

    @Test
    void registersJustTheOwnerUpdateProvidersThatGuiceConstructsAndInjects() throws Exception {
        Module owner = EnterpriseService.class.getModule();
        var registered = new ArrayList<String>();
        var providers = ServiceLoader.load(ISystemUpdate.class).stream()
                .map(ServiceLoader.Provider::type)
                .filter(type -> type.getModule() == owner && type.isAnnotationPresent(SortedUpdate.class))
                .sorted(Comparator.<Class<? extends ISystemUpdate>>comparingInt(
                                type -> type.getAnnotation(SortedUpdate.class).sortOrder())
                        .thenComparing(Class::getName))
                .toList();
        for (var type : providers) {
            var injection = InjectionPoint.forInstanceMethodsAndFields(type);
            if (injection.isEmpty()) continue;

            // ServiceLoader and the Guice runtime must continue to agree on the provider constructor.
            assertEquals(
                    type.getDeclaredConstructor(),
                    InjectionPoint.forConstructorOf(type).getMember());
            String fields = injection.stream()
                    .map(point ->
                            assertInstanceOf(Field.class, point.getMember()).getName())
                    .sorted()
                    .map(name -> "{\"name\":\"" + name + "\"}")
                    .collect(Collectors.joining(","));
            registered.add("{\"type\":\"" + type.getName()
                    + "\",\"methods\":[{\"name\":\"<init>\",\"parameterTypes\":[]}],\"fields\":["
                    + fields + "]}");
        }
        assertEquals(8, registered.size(), "Discovery must see the native update injection providers");
        try (var resource = owner.getResourceAsStream(METADATA)) {
            assertNotNull(resource, METADATA);
            String actual = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
            assertEquals("{\"reflection\":[" + String.join(",", registered) + "]}", actual.replaceAll("\\s+", ""));
        }
    }
}
