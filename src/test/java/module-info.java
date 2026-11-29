import com.guicedee.activitymaster.PostgreSQLTestDBModule;
import com.guicedee.activitymaster.MongoTestDBModule;
import com.guicedee.client.services.lifecycle.IGuiceModule;

open module activity.master.test {
    exports com.guicedee.activitymaster;

    requires transitive com.entityassist;
    requires transitive com.guicedee.persistence;
    requires org.junit.jupiter.api;
    requires org.mockito;
    requires junit;
    requires java.xml;
    requires jakarta.xml.bind;
    requires jakarta.persistence;
    requires transitive org.hibernate.reactive;
    requires io.smallrye.mutiny;
    requires com.google.guice;
    requires static lombok;
    requires org.testcontainers;
    requires io.vertx.sql.client.pg;
    requires io.vertx.mongo.client;
    requires io.vertx.core;
    requires com.guicedee.activitymaster.fsdm;
    requires com.graphqljava;

    uses com.guicedee.vertx.graphql.services.IGraphQLSchemaProvider;
    uses com.guicedee.activitymaster.fsdm.client.services.systems.ISystemUpdate;
    uses com.guicedee.activitymaster.fsdm.client.services.systems.IMasterSystem;

    provides IGuiceModule with
            PostgreSQLTestDBModule,
            MongoTestDBModule;
}
