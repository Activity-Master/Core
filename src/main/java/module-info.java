import com.guicedee.activitymaster.fsdm.client.services.events.IOnSystemInstall;
import com.guicedee.activitymaster.fsdm.client.services.events.IOnSystemUpdate;
import com.guicedee.activitymaster.fsdm.client.services.systems.IMasterSystem;
import com.guicedee.activitymaster.fsdm.db.ActivityMasterDBModule;
import com.guicedee.activitymaster.fsdm.db.ActivityMasterMongoModule;
import com.guicedee.activitymaster.fsdm.implementations.*;
import com.guicedee.activitymaster.fsdm.injections.*;
import com.guicedee.activitymaster.fsdm.systems.*;
import com.guicedee.client.services.lifecycle.IGuiceConfigurator;
import com.guicedee.client.services.lifecycle.IGuiceModule;
import com.guicedee.client.services.lifecycle.IGuicePostStartup;
import com.guicedee.client.services.config.IGuiceScanModuleInclusions;

module com.guicedee.activitymaster.fsdm {
    requires static com.guicedee.nativeimage;
    requires com.guicedee.jsonrepresentation;
    requires static com.azure.core;
    requires static com.azure.identity;
    requires static com.azure.security.keyvault.keys;
    requires static reactor.core;

    exports com.guicedee.activitymaster.fsdm.encryption;

    requires transitive com.guicedee.activitymaster.fsdm.client;
    requires transitive com.guicedee.rest;
    requires transitive com.guicedee.vertx.graphql;
    requires transitive com.guicedee.service.registry;

    // OpenAPI 3.1 (Swagger) annotation support + browsable UI
    requires transitive com.guicedee.openapi;
    requires transitive io.vertx.sql.client.pg;

    // MongoDB document store for JSON resource-item payloads (ResourceItemJsonStore / ActivityMasterMongoModule)
    requires io.vertx.mongo.client;
    requires com.guicedee.xmlrepresentation;

    // Vert.x auth model used by the ActivityMaster auth bridge (no MicroProfile dependency)

    requires transitive com.ongres.scram.client;
    requires static lombok;
    requires jakarta.activation;
    requires jakarta.annotation;
    requires java.naming;
    requires com.formdev.flatlaf;
    requires java.logging;
    requires org.apache.commons.compress;
    // requires tm.bitronix.btm;
    requires org.jboss.logging;
    requires org.apache.logging.log4j.core;
    requires static io.vertx.web.graphql;
    requires transitive com.ehcache;
    // requires transitive cache.annotations.ri.guice;
    requires transitive org.hibernate.orm.jcache;

    provides IGuiceModule with
            EventInterceptorsBinder,
            ActivityMasterDBModule,
            ActivityMasterMongoModule,
            ActivityMasterBinder,
            EnterpriseBinder,
            ClassificationConceptsBinder,
            ClassificationsBinder,
            SystemsBinder,
            InvolvedPartiesBinder,
            ResourceItemBinder,
            SecurityTokensBinder,
            ActiveFlagBinder,
            EventsBinder,
            AddressBinder,
            ArrangementsBinder,
            ProductsBinder,
            RulesBinder,
            ActivityMasterSystemBinder,
            PasswordsServiceBinder;
    provides IGuiceConfigurator with
            ActivityMasterScanConfiguration;
    provides com.guicedee.vertx.graphql.services.IGraphQLSchemaProvider with
            com.guicedee.activitymaster.fsdm.graphql.FsdmGraphQLSchemaProvider;
    provides IMasterSystem with
            EnterpriseSystem,
            ActiveFlagSystem,
            SystemsSystem,
            ClassificationsDataConceptSystem,
            ClassificationsSystem,
            AddressSystem,
            InvolvedPartySystem,
            SecurityTokenSystem,
            ArrangementsSystem,
            EventsSystem,
            ResourceItemSystem,
            ProductsSystem,
            RulesSystem,
            TimeSystem;

    // provides IGuicedHazelcastServerConfig with HazelcastServerConfig;
    // provides com.guicedee.guicedhazelcast.services.IGuicedHazelcastClientConfig with HazelcastClientConfig;
    provides IGuiceScanModuleInclusions with
            ActivityMasterModuleInclusion;
    provides IGuicePostStartup with
            ActivityMasterPostStartup,
            ActivityMasterDBModule;

    uses IOnSystemUpdate;
    uses com.guicedee.activitymaster.fsdm.client.services.systems.ISystemUpdate;
    uses IOnSystemInstall;

    exports com.guicedee.activitymaster.fsdm;
    exports com.guicedee.activitymaster.fsdm.services;
    exports com.guicedee.activitymaster.fsdm.db.abstraction to
            com.guicedee.activitymaster.geography,
            com.guicedee.activitymaster.wallet,
            com.guicedee.activitymaster.payments,
            com.guicedee.activitymaster.marketplace,
            com.guicedee.activitymaster.notifications;
    exports com.guicedee.activitymaster.fsdm.db.entities.arrangement to
            com.guicedee.activitymaster.wallet,
            com.guicedee.activitymaster.payments,
            com.guicedee.activitymaster.marketplace;
    exports com.guicedee.activitymaster.fsdm.db.entities.events to
            com.guicedee.activitymaster.wallet,
            com.guicedee.activitymaster.payments,
            com.guicedee.activitymaster.marketplace,
            com.guicedee.activitymaster.notifications;
    exports com.guicedee.activitymaster.fsdm.transactions;
    exports com.guicedee.activitymaster.fsdm.plugins;

    opens com.guicedee.activitymaster.fsdm.plugins to
            com.google.guice;

    provides com.guicedee.activitymaster.fsdm.client.services.systems.ISystemUpdate with
            com.guicedee.activitymaster.fsdm.plugins.PluginInstall,
            com.guicedee.activitymaster.fsdm.plugins.BuiltInPluginsInstall,
            com.guicedee.activitymaster.fsdm.plugins.PluginArchitectureInstall,
            com.guicedee.activitymaster.fsdm.plugins.PluginAgeRatingInstall,
            com.guicedee.activitymaster.fsdm.injections.updates.AddressBaseSetup,
            com.guicedee.activitymaster.fsdm.injections.updates.ArrangementsBaseSetup,
            com.guicedee.activitymaster.fsdm.injections.updates.ClassificationBaseSetup,
            com.guicedee.activitymaster.fsdm.injections.updates.EventsBaseSetup,
            com.guicedee.activitymaster.fsdm.injections.updates.ProductsBaseSetup,
            com.guicedee.activitymaster.fsdm.injections.updates.ResourceItemsBaseSetup,
            com.guicedee.activitymaster.fsdm.injections.updates.TimeServiceSetup,
            com.guicedee.activitymaster.fsdm.injections.updates.UnknownResourceItemTypeSetup;

    uses com.guicedee.activitymaster.fsdm.plugins.IAgeProfileProvider;

    opens com.guicedee.activitymaster.fsdm.transactions to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            net.bytebuddy;

    // ActivityMaster-native Vert.x auth bridge
    exports com.guicedee.activitymaster.fsdm.auth;

    opens com.guicedee.activitymaster.fsdm.auth to
            com.google.guice;

    // Internal password/column protection utilities — test-only export for compatibility tests.
    exports com.guicedee.activitymaster.fsdm.api to
            activity.master.test;
    exports com.guicedee.activitymaster.fsdm.services.system;
    exports com.guicedee.activitymaster.fsdm.db.entities.time;

    opens com.guicedee.activitymaster.fsdm to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind,
            net.bytebuddy;

    // opens com.guicedee.activitymaster.fsdm.rest to com.google.guice, org.hibernate.orm.core, org.hibernate.reactive,
    // com.entityassist, tools.jackson.databind, net.bytebuddy,com.guicedee.rest;

    opens com.guicedee.activitymaster.fsdm.rest.arrangement to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind,
            net.bytebuddy,
            com.guicedee.rest,
            activity.master.test;
    opens com.guicedee.activitymaster.fsdm.rest.resourceitem to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind,
            net.bytebuddy,
            com.guicedee.rest;
    opens com.guicedee.activitymaster.fsdm.rest.event to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind,
            net.bytebuddy,
            com.guicedee.rest;
    opens com.guicedee.activitymaster.fsdm.rest.party to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind,
            net.bytebuddy,
            com.guicedee.rest;
    opens com.guicedee.activitymaster.fsdm.rest.classification to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind,
            net.bytebuddy,
            com.guicedee.rest;
    opens com.guicedee.activitymaster.fsdm.rest.rules to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind,
            net.bytebuddy,
            com.guicedee.rest;
    opens com.guicedee.activitymaster.fsdm.rest.security to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind,
            net.bytebuddy,
            com.guicedee.rest;
    opens com.guicedee.activitymaster.fsdm.implementations to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind,
            com.guicedee.activitymaster.geography;
    opens com.guicedee.activitymaster.fsdm.implementations.interceptors to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind;
    opens com.guicedee.activitymaster.fsdm.db to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.db.abstraction to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.abstraction.builders;

    opens com.guicedee.activitymaster.fsdm.db.abstraction.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.graphql;

    opens com.guicedee.activitymaster.fsdm.db.entities.enterprise to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            com.guicedee.activitymaster.geography,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.enterprise.builders;

    opens com.guicedee.activitymaster.fsdm.db.entities.enterprise.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            com.guicedee.activitymaster.geography,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.systems.builders;

    opens com.guicedee.activitymaster.fsdm.db.entities.systems.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            com.guicedee.activitymaster.geography,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.db.entities.activeflag to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.activeflag.builders;

    opens com.guicedee.activitymaster.fsdm.db.entities.activeflag.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.db.entities.address to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.address to
            activity.master.test;
    exports com.guicedee.activitymaster.fsdm.db.entities.address.builders;

    opens com.guicedee.activitymaster.fsdm.db.entities.address.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.db.entities.arrangement to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.arrangement.builders;

    opens com.guicedee.activitymaster.fsdm.db.entities.arrangement.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.db.entities.classifications to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            com.guicedee.activitymaster.geography,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.classifications.builders;

    opens com.guicedee.activitymaster.fsdm.db.entities.classifications.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            com.guicedee.activitymaster.geography,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.db.entities.events to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.events.builders;

    opens com.guicedee.activitymaster.fsdm.db.entities.events.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.geography;

    opens com.guicedee.activitymaster.fsdm.db.entities.geography to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            com.guicedee.activitymaster.geograph,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.geography.builders;

    opens com.guicedee.activitymaster.fsdm.db.entities.geography.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            com.guicedee.activitymaster.geography,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.db.entities.involvedparty to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;
    // Qualified access for encryption round-trip tests and Wallet Master's FSDM row checks.
    exports com.guicedee.activitymaster.fsdm.db.entities.involvedparty to
            activity.master.test,
            com.guicedee.activitymaster.wallet,
            com.guicedee.activitymaster.payments,
            com.guicedee.activitymaster.marketplace,
            com.guicedee.activitymaster.profiles;
    exports com.guicedee.activitymaster.fsdm.db.entities.involvedparty.builders;

    opens com.guicedee.activitymaster.fsdm.db.entities.involvedparty.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.db.entities.product to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.product to
            com.guicedee.activitymaster.marketplace;
    exports com.guicedee.activitymaster.fsdm.db.entities.product.builders;

    opens com.guicedee.activitymaster.fsdm.db.entities.product.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.db.entities.rules to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.rules.builders;

    opens com.guicedee.activitymaster.fsdm.db.entities.rules.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.db.entities.resourceitem to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.resourceitem.builders;

    opens com.guicedee.activitymaster.fsdm.db.entities.resourceitem.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.db.entities.security to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.security to
            activity.master.test;
    exports com.guicedee.activitymaster.fsdm.db.entities.security.builders;

    opens com.guicedee.activitymaster.fsdm.db.entities.security.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.db.entities.systems to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            com.guicedee.activitymaster.geography,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.db.entities.time to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.time.builders;

    opens com.guicedee.activitymaster.fsdm.db.entities.time.builders to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            com.guicedee.guicedinjection,
            com.guicedee.client,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.injections;

    opens com.guicedee.activitymaster.fsdm.injections to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.injections.updates to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.services to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind,
            net.bytebuddy;
    opens com.guicedee.activitymaster.fsdm.services.system to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.systems;

    opens com.guicedee.activitymaster.fsdm.systems to
            com.google.guice,
            org.hibernate.orm.core,
            org.hibernate.reactive,
            com.entityassist,
            tools.jackson.databind,
            net.bytebuddy;

    exports com.guicedee.activitymaster.fsdm.db.entities.systems to
            com.guicedee.activitymaster.geography,
            activity.master.test,
            com.guicedee.activitymaster.payments;
    exports com.guicedee.activitymaster.fsdm.db.entities.enterprise to
            com.guicedee.activitymaster.geography;
    exports com.guicedee.activitymaster.fsdm.db.entities.classifications to
            com.guicedee.activitymaster.marketplace,
            com.guicedee.activitymaster.geography,
            activity.master.test,
            com.guicedee.activitymaster.wallet,
            com.guicedee.activitymaster.payments,
            com.guicedee.activitymaster.profiles;

    // exports com.guicedee.activitymaster.fsdm.db.entities.geography to com.guicedee.activitymaster.geography;
    exports com.guicedee.activitymaster.fsdm.db.entities.rules to
            com.guicedee.activitymaster.geography;
    exports com.guicedee.activitymaster.fsdm.db.entities.resourceitem to
            com.guicedee.activitymaster.geography,
            activity.master.test,
            com.guicedee.activitymaster.marketplace,
            com.guicedee.activitymaster.notifications;
    exports com.guicedee.activitymaster.fsdm.implementations to
            com.guicedee.activitymaster.geography;
    exports com.guicedee.activitymaster.fsdm.db;

    // exports com.guicedee.activitymaster.fsdm.rest;
    exports com.guicedee.activitymaster.fsdm.rest.arrangement;
    exports com.guicedee.activitymaster.fsdm.rest.resourceitem;
    exports com.guicedee.activitymaster.fsdm.rest.event;
    exports com.guicedee.activitymaster.fsdm.rest.party;
    exports com.guicedee.activitymaster.fsdm.rest.product;
    exports com.guicedee.activitymaster.fsdm.rest.classification;
    exports com.guicedee.activitymaster.fsdm.rest.rules;
    exports com.guicedee.activitymaster.fsdm.rest.security;

    // App-level @OpenAPIDefinition holder — scanned for the global API document
    exports com.guicedee.activitymaster.fsdm.rest;

    opens com.guicedee.activitymaster.fsdm.rest to
            com.google.guice,
            tools.jackson.databind,
            com.guicedee.rest;
    opens db;

    provides com.guicedee.nativeimage.GuiceNativeConfiguration with
            com.guicedee.activitymaster.fsdm.nativeimage.ActivityMasterNativeInterception;
}
