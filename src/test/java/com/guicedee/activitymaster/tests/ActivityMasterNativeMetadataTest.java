package com.guicedee.activitymaster.tests;

import com.guicedee.activitymaster.fsdm.EnterpriseService;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import org.hibernate.boot.MetadataBuilder;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.engine.jdbc.mutation.internal.StandardMutationExecutorService;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.Property;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActivityMasterNativeMetadataTest {
    private static final Module OWNER = EnterpriseService.class.getModule();
    private static final String NATIVE_RESOURCES = "META-INF/native-image/com.activity-master/activity-master/";
    private static final String METADATA_FILE = "/reachability-metadata.json";
    private static final String OUTPUT_PROPERTY = "activitymaster.native.metadata.dir";

    @Test
    void packagedFieldsMatchTheDeclaredPersistenceUnit() throws Exception {
        var unit = persistenceUnit();
        var registry = new StandardServiceRegistryBuilder()
                .applySetting("hibernate.dialect", unit.dialect())
                .applySetting("jakarta.persistence.validation.mode", unit.validation())
                .applySetting("hibernate.tooling.schema.apply_validation_constraints", "disabled")
                .applySetting("hibernate.boot.allow_jdbc_metadata_access", false)
                .applySetting(
                        "hibernate.connection.provider_class",
                        "org.hibernate.engine.jdbc.connections.internal.UserSuppliedConnectionProviderImpl")
                .applySetting("hibernate.hbm2ddl.auto", "none")
                .applySetting("hibernate.cache.use_second_level_cache", false)
                .applySetting("hibernate.jdbc.mutation.executor", new StandardMutationExecutorService(0))
                .build();
        try {
            var sources = new MetadataSources(registry);
            var declared = new HashSet<Class<?>>();
            var converters = new ArrayList<Class<?>>();
            for (var className : unit.classes()) {
                var type = Class.forName(className, false, ActivityMasterNativeMetadataTest.class.getClassLoader());
                declared.add(type);
                if (type.isAnnotationPresent(Converter.class)) {
                    converters.add(type);
                } else {
                    sources.addAnnotatedClass(type);
                }
            }
            var builder = sources.getMetadataBuilder();
            converters.forEach(type -> addConverter(builder, type));
            var metadata = builder.build();
            var fields = new TreeMap<String, Set<String>>();
            for (var binding : metadata.getEntityBindings()) {
                Class<?> type = binding.getMappedClass();
                assertTrue(declared.contains(type), type::getName);
                var identifier = binding.getIdentifierProperty();
                if (identifier != null) {
                    collect(identifier, type, fields);
                } else if (binding.getIdentifier() instanceof Component embedded) {
                    collect(embedded, fields);
                }
                for (var property : binding.getPropertyClosure()) {
                    collect(property, type, fields);
                }
            }
            for (var collection : metadata.getCollectionBindings()) {
                if (collection.getElement() instanceof Component embedded) {
                    collect(embedded, fields);
                }
            }

            var metamodel = new TreeMap<String, Set<String>>();
            try (var sessionFactory = metadata.buildSessionFactory()) {
                for (var type : sessionFactory.getMetamodel().getManagedTypes()) {
                    var entity = type.getJavaType();
                    if (entity.getModule() != OWNER) {
                        continue;
                    }
                    var generated = Class.forName(OWNER, entity.getName() + "_");
                    if (generated == null) {
                        continue;
                    }
                    add(metamodel, generated.getName(), "class_");
                    for (var attribute : type.getDeclaredAttributes()) {
                        add(metamodel, generated.getName(), attribute.getName());
                    }
                }
            }
            assertTrue(
                    fields.getOrDefault("com.guicedee.activitymaster.fsdm.db.entities.activeflag.ActiveFlag", Set.of())
                            .contains("id"));
            verifyOrGenerate("persistence-fields", fields);
            verifyOrGenerate("static-metamodel", metamodel);
        } finally {
            StandardServiceRegistryBuilder.destroy(registry);
        }
    }

    private static PersistenceUnit persistenceUnit() throws Exception {
        var xml = DocumentBuilderFactory.newInstance();
        xml.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        try (var input = OWNER.getResourceAsStream("META-INF/persistence.xml")) {
            assertNotNull(input, "ActivityMaster persistence descriptor");
            var units = xml.newDocumentBuilder().parse(input).getElementsByTagName("persistence-unit");
            assertEquals(1, units.getLength());
            var unit = (Element) units.item(0);
            assertEquals("ActivityMaster", unit.getAttribute("name"));
            assertEquals(
                    "true",
                    unit.getElementsByTagName("exclude-unlisted-classes")
                            .item(0)
                            .getTextContent()
                            .strip());
            var classes = new TreeSet<String>();
            var declarations = unit.getElementsByTagName("class");
            for (int i = 0; i < declarations.getLength(); i++) {
                classes.add(declarations.item(i).getTextContent().strip());
            }
            var properties = unit.getElementsByTagName("property");
            for (int i = 0; i < properties.getLength(); i++) {
                var property = (Element) properties.item(i);
                if ("hibernate.dialect".equals(property.getAttribute("name"))) {
                    return new PersistenceUnit(
                            classes,
                            property.getAttribute("value"),
                            unit.getElementsByTagName("validation-mode")
                                    .item(0)
                                    .getTextContent()
                                    .strip());
                }
            }
            throw new IllegalStateException("ActivityMaster persistence unit must declare its dialect");
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void addConverter(MetadataBuilder builder, Class<?> type) {
        builder.applyAttributeConverter((Class) type.asSubclass(AttributeConverter.class));
    }

    private static void collect(Property property, Class<?> type, Map<String, Set<String>> fields) {
        if (property.getGetter(type).getMember() instanceof Field field
                && field.getDeclaringClass().getModule() == OWNER) {
            add(fields, field.getDeclaringClass().getName(), field.getName());
        }
        if (property.getValue() instanceof Component embedded) {
            collect(embedded, fields);
        }
    }

    private static void collect(Component component, Map<String, Set<String>> fields) {
        if (component.isDynamic() || component.getComponentClassName() == null) {
            return;
        }
        for (var property : component.getProperties()) {
            collect(property, component.getComponentClass(), fields);
        }
    }

    private static void add(Map<String, Set<String>> fields, String type, String name) {
        fields.computeIfAbsent(type, ignored -> new TreeSet<>()).add(name);
    }

    private static void verifyOrGenerate(String directory, Map<String, Set<String>> fields) throws IOException {
        var entries = fields.entrySet().stream()
                .map(entry -> {
                    var names = entry.getValue().stream()
                            .map(name -> "        {\n          \"name\": \"%s\"\n        }".formatted(name))
                            .toList();
                    return "    {\n      \"type\": \"%s\",\n      \"fields\": [\n%s\n      ]\n    }"
                            .formatted(entry.getKey(), String.join(",\n", names));
                })
                .toList();
        var json = "{\n  \"reflection\": [\n" + String.join(",\n", entries) + "\n  ]\n}\n";
        var resource = NATIVE_RESOURCES + directory + METADATA_FILE;
        var output = System.getProperty(OUTPUT_PROPERTY);
        if (output != null) {
            var file = Path.of(output).resolve(resource);
            Files.createDirectories(file.getParent());
            Files.writeString(file, json, StandardCharsets.UTF_8);
        } else {
            try (var packaged = OWNER.getResourceAsStream(resource)) {
                assertNotNull(packaged, resource);
                assertEquals(json, new String(packaged.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n"), resource);
            }
        }
    }

    private record PersistenceUnit(Set<String> classes, String dialect, String validation) {}
}
