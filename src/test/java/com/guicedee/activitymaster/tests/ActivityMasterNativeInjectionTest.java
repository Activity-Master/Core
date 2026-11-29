package com.guicedee.activitymaster.tests;

import com.google.inject.gee.InjectionPoint;
import com.guicedee.activitymaster.fsdm.AddressService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Member;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActivityMasterNativeInjectionTest {
    @Test
    void registersTheAddressServiceConstructorAndInjectedFields() throws Exception {
        var type = AddressService.class;
        assertEquals(
                type.getDeclaredConstructor(),
                InjectionPoint.forConstructorOf(type).getMember());
        assertEquals(
                List.of("classificationServiceProvider", "partyPhones", "structuredAddresses"),
                InjectionPoint.forInstanceMethodsAndFields(type).stream()
                        .map(InjectionPoint::getMember)
                        .map(Member::getName)
                        .sorted()
                        .toList());

        try (var resource = type.getModule()
                .getResourceAsStream(
                        "META-INF/native-image/com.activity-master/activity-master/injection/reachability-metadata.json")) {
            assertNotNull(resource);
            var metadata = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
            var entry = """
                    {"type": "com.guicedee.activitymaster.fsdm.AddressService",
                     "methods": [{"name": "<init>", "parameterTypes": []}],
                     "fields": [{"name": "classificationServiceProvider"}, {"name": "partyPhones"},
                                {"name": "structuredAddresses"}]}
                    """;
            assertTrue(metadata.replaceAll("\\s+", "").contains(entry.replaceAll("\\s+", "")));
        }
    }
}
