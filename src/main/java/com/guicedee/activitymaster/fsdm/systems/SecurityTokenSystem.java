package com.guicedee.activitymaster.fsdm.systems;

import com.google.inject.Inject;
import com.guicedee.activitymaster.fsdm.client.services.*;
import com.guicedee.activitymaster.fsdm.client.services.administration.MasterDefaultSystem;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.activeflag.IActiveFlag;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.base.IWarehouseCoreTable;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.classifications.IClassification;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.systems.ISystems;
import com.guicedee.activitymaster.fsdm.client.services.classifications.*;
import com.guicedee.activitymaster.fsdm.client.services.systems.IMasterSystem;
import com.guicedee.activitymaster.fsdm.db.abstraction.WarehouseCoreTable;
import com.guicedee.activitymaster.fsdm.db.entities.activeflag.ActiveFlag;
import com.guicedee.activitymaster.fsdm.db.entities.arrangement.*;
import com.guicedee.activitymaster.fsdm.db.entities.classifications.*;
import com.guicedee.activitymaster.fsdm.db.entities.enterprise.EnterpriseXClassification;
import com.guicedee.activitymaster.fsdm.db.entities.events.EventType;
import com.guicedee.activitymaster.fsdm.db.entities.involvedparty.*;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItemType;
import com.guicedee.activitymaster.fsdm.db.entities.security.SecurityToken;
import com.guicedee.activitymaster.fsdm.db.entities.systems.Systems;
import com.guicedee.activitymaster.fsdm.db.entities.systems.SystemsXClassification;
import com.guicedee.client.IGuiceContext;
// import jakarta.transaction.Transactional;
import io.smallrye.mutiny.Uni;
import jakarta.persistence.NoResultException;
import lombok.extern.log4j.Log4j2;
import org.hibernate.reactive.mutiny.Mutiny;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.guicedee.activitymaster.fsdm.client.services.ISecurityTokenService.*;
import static com.guicedee.activitymaster.fsdm.client.services.ISystemsService.ActivityMasterSystemName;

@Log4j2
public class SecurityTokenSystem extends MasterDefaultSystem<SecurityTokenSystem>
        implements IMasterSystem<SecurityTokenSystem> {

    @Inject
    private IClassificationService<?> classificationService;

    @Inject
    private ISecurityTokenService<?> securityTokenService;

    @Inject
    private Mutiny.SessionFactory sessionFactory;

    @Inject
    private ISystemsService<?> systemsService;

    /**
     * Pre-resolved, shared security context for the in-progress install. The canonical group/folder
     * tokens, enterprise and active-flag are identical for every record across every table, so they
     * are resolved <em>once</em> and reused while batch-inserting default security on stateless
     * sessions. Reset at the start of each {@link #createDefaults} run so it never leaks across
     * enterprises.
     */
    private DefaultSecurityContext defaultSecurityContext;

    /** Immutable holder for the shared default-security context (tokens + enterprise + active flag). */
    private record DefaultSecurityContext(
            Map<String, ISecurityToken<?, ?>> tokens, IEnterprise<?, ?> enterprise, IActiveFlag<?, ?> activeFlag) {}

    @Override
    public Uni<ISystems<?, ?>> registerSystem(Mutiny.StatelessSession session, IEnterprise<?, ?> enterprise) {
        log.info("🚀 Registering Security Token System for enterprise: '{}'", enterprise.getName());
        log.debug("📋 Creating Security Token System with session: {}", session.hashCode());

        return systemsService
                .create(session, enterprise, getSystemName(), getSystemDescription())
                .chain(system -> {
                    log.debug(
                            "✅ Created Security Token System: '{}' with session: {}",
                            system.getName(),
                            session.hashCode());

                    // Chain the registerNewSystem call properly
                    return getSystem(session, enterprise)
                            .chain(sys -> systemsService.registerNewSystem(session, enterprise, sys))
                            .onItem()
                            .invoke(() -> {
                                log.debug("✅ Registered system: {}", getSystemName());
                                log.info(
                                        "🎉 Successfully registered Security Token System for enterprise: '{}'",
                                        enterprise.getName());
                            })
                            .onFailure()
                            .invoke(error -> log.error("❌ Error registering system: {}", error.getMessage(), error))
                            .chain(() -> Uni.createFrom().item(system)); // Chain back to return the original system
                })
                .onFailure()
                .invoke(error -> log.error(
                        "❌ Failed to create Security Token System: '{}' with session {}: {}",
                        getSystemName(),
                        session.hashCode(),
                        error.getMessage(),
                        error))
                .map(result -> result);
    }

    /**
     * Genuinely stateless variant of {@link #createDefaults(Mutiny.StatelessSession, IEnterprise)} — provisions the
     * entire security structure (classifications, token hierarchy, access-grant matrix, default-security
     * for every bootstrap table and the ActivityMaster involved party) on the supplied
     * {@link Mutiny.StatelessSession} <strong>without bridging</strong> to a managed session.
     * <p>
     * Running the whole bootstrap inside a single stateless transaction is actually advantageous: stateless
     * inserts execute immediately (read-your-writes within the same DB transaction), so the group/folder
     * tokens created earlier in the flow are visible to the later apply-defaults phases. The token create /
     * grant / link / apply-defaults steps all use the stateless primitives on {@code ISecurityTokenService}
     * (scalar existence checks + {@code session.insert} + projected row-id security inserts), so the
     * persistence context never grows and no {@code @Cacheable}+eager entity is hydrated.
     * <p>
     * Must be invoked as a top-level call (not nested inside another open transaction).
     */
    @Override
    public Uni<Void> createDefaults(Mutiny.StatelessSession session, IEnterprise<?, ?> enterprise) {
        logProgress("Security Token Service", "Starting Security Structure Checks/Install (stateless)");
        log.info("🔐 (stateless) Creating security token defaults for enterprise: '{}'", enterprise.getName());

        // Fresh install run: drop any context cached from a previous enterprise.
        defaultSecurityContext = null;

        return systemsService
                .findSystem(session, enterprise, ActivityMasterSystemName)
                .onItem()
                .invoke(activityMasterSystem ->
                        log.debug("(stateless) Found ActivityMaster system: '{}'", activityMasterSystem.getName()))
                .onFailure()
                .invoke(error ->
                        log.error("(stateless) Failed to find ActivityMaster system: {}", error.getMessage(), error))
                .chain(activityMasterSystem -> createSecurityDefaults(session, enterprise, activityMasterSystem))
                .replaceWithVoid();
    }

    private Uni<Void> createSecurityDefaults(
            Mutiny.StatelessSession session, IEnterprise<?, ?> enterprise, ISystems<?, ?> system) {
        log.info("🔐 (stateless) Creating security defaults for enterprise: '{}'", enterprise.getName());

        return createSecurityClassifications(session, enterprise, system)
                .chain(v -> createSecurityTokens(session, enterprise, system))
                // Grant the identity link only once its group folders can be resolved.
                .chain(rootToken -> createGroupsAndFolders(session, enterprise, rootToken, system)
                        .chain(v -> enterprise.addOrUpdateClassification(
                                session,
                                EnterpriseClassifications.EnterpriseIdentity,
                                (String) null,
                                rootToken.getSecurityToken(),
                                system)))
                .chain(v -> applyDefaultsToNewEnterprise(session, enterprise, system))
                .chain(v -> createActivityMasterInvolvedParty(session, enterprise, system))
                .chain(v -> applyDefaultsToNewEnterpriseAfterActivityMaster(session, enterprise, system))
                .onItem()
                .invoke(() -> log.info(
                        "✅ (stateless) Security defaults created successfully for enterprise: '{}'",
                        enterprise.getName()))
                .onFailure()
                .invoke(error -> log.error(
                        "❌ (stateless) Failed to create security defaults for enterprise '{}': {}",
                        enterprise.getName(),
                        error.getMessage(),
                        error))
                .replaceWithVoid();
    }

    private Uni<Void> createSecurityClassifications(
            Mutiny.StatelessSession session, IEnterprise<?, ?> enterprise, ISystems<?, ?> system) {
        log.info("🏷️ (stateless) Creating security classifications for enterprise: '{}'", enterprise.getName());

        return classificationService
                .create(session, enterprise.getName(), enterprise.getName(), system)
                .chain(entClassification -> classificationService
                        .create(
                                session,
                                SecurityTokenClassifications.UserGroup.toString(),
                                SecurityTokenClassifications.UserGroup.toString(),
                                EnterpriseClassificationDataConcepts.SecurityTokenXSecurityToken,
                                system,
                                1,
                                entClassification)
                        .chain(v -> classificationService.create(
                                session,
                                SecurityTokenClassifications.User.toString(),
                                SecurityTokenClassifications.User.toString(),
                                EnterpriseClassificationDataConcepts.SecurityTokenXSecurityToken,
                                system,
                                2))
                        .chain(v -> classificationService.create(
                                session,
                                SecurityTokenClassifications.Guests.toString(),
                                SecurityTokenClassifications.Guests.toString(),
                                EnterpriseClassificationDataConcepts.SecurityTokenXSecurityToken,
                                system,
                                2))
                        .chain(v -> classificationService.create(
                                session,
                                SecurityTokenClassifications.Visitors.toString(),
                                SecurityTokenClassifications.Visitors.toString(),
                                EnterpriseClassificationDataConcepts.SecurityTokenXSecurityToken,
                                system,
                                2))
                        .chain(v -> classificationService.create(
                                session,
                                SecurityTokenClassifications.Registered.toString(),
                                SecurityTokenClassifications.Registered.toString(),
                                EnterpriseClassificationDataConcepts.SecurityTokenXSecurityToken,
                                system,
                                2))
                        .chain(v -> classificationService.create(
                                session,
                                SecurityTokenClassifications.Application.toString(),
                                SecurityTokenClassifications.Application.toString(),
                                EnterpriseClassificationDataConcepts.SecurityTokenXSecurityToken,
                                system,
                                3))
                        .chain(v -> classificationService.create(
                                session,
                                UserGroupSecurityTokenClassifications.System.toString(),
                                UserGroupSecurityTokenClassifications.System.toString(),
                                EnterpriseClassificationDataConcepts.SecurityTokenXSecurityToken,
                                system,
                                4))
                        .chain(v -> classificationService.create(
                                session,
                                SecurityTokenClassifications.Plugin.toString(),
                                SecurityTokenClassifications.Plugin.toString(),
                                EnterpriseClassificationDataConcepts.SecurityTokenXSecurityToken,
                                system,
                                5))
                        .chain(v -> classificationService.create(
                                session,
                                SecurityTokenClassifications.Identity.toString(),
                                "A security token identity",
                                EnterpriseClassificationDataConcepts.SecurityTokenXClassification,
                                system,
                                1,
                                entClassification))
                        .invoke(() -> {
                            log.info("✅ (stateless) All security classifications created successfully");
                            logProgress("Security Token Service", "Security Classifications Installed", 11);
                        }))
                .replaceWithVoid();
    }

    private Uni<ISecurityToken<?, ?>> createSecurityTokens(
            Mutiny.StatelessSession session, IEnterprise<?, ?> enterprise, ISystems<?, ?> system) {
        log.info("🎫 (stateless) Creating security tokens for enterprise: '{}'", enterprise.getName());

        String description =
                enterprise.getDescription().isEmpty() ? "An enterprise-wide project" : enterprise.getDescription();

        return securityTokenService
                .create(session, enterprise.getName(), enterprise.getName(), description, system)
                .chain(rootToken -> securityTokenService
                        .grantAccessToToken(session, rootToken, rootToken, false, false, false, false, system)
                        .invoke(() -> {
                            logProgress("Security Token Service", "Enterprise Security Validated", 3);
                            log.info(
                                    "✅ (stateless) Successfully created security tokens for enterprise: '{}'",
                                    enterprise.getName());
                        })
                        .replaceWith(rootToken));
    }

    private Uni<Void> createGroupsAndFolders(
            Mutiny.StatelessSession session,
            IEnterprise<?, ?> enterprise,
            ISecurityToken<?, ?> rootToken,
            ISystems<?, ?> system) {
        log.info("👥 (stateless) Creating groups and folders for enterprise: '{}'", enterprise.getName());

        // Create all security tokens sequentially (one operation at a time on a stateless session).
        return securityTokenService
                .create(
                        session,
                        SecurityTokenClassifications.UserGroup.toString(),
                        UserGroupSecurityTokenClassifications.Everyone.toString(),
                        UserGroupSecurityTokenClassifications.Everyone.classificationDescription(),
                        system)
                .chain(everyoneToken -> securityTokenService
                        .create(
                                session,
                                SecurityTokenClassifications.UserGroup.toString(),
                                UserGroupSecurityTokenClassifications.Everywhere.toString(),
                                UserGroupSecurityTokenClassifications.Everywhere.classificationDescription(),
                                system)
                        .map(everywhereToken -> new ISecurityToken<?, ?>[] {everyoneToken, everywhereToken}))
                .chain(t -> securityTokenService
                        .create(
                                session,
                                SecurityTokenClassifications.UserGroup.toString(),
                                UserGroupSecurityTokenClassifications.Administrators.toString(),
                                UserGroupSecurityTokenClassifications.Administrators.classificationDescription(),
                                system)
                        .map(tok -> append(t, tok)))
                .chain(t -> securityTokenService
                        .create(
                                session,
                                SecurityTokenClassifications.UserGroup.toString(),
                                SecurityTokenClassifications.Guests.toString(),
                                SecurityTokenClassifications.Guests.classificationDescription(),
                                system)
                        .map(tok -> append(t, tok)))
                .chain(t -> securityTokenService
                        .create(
                                session,
                                SecurityTokenClassifications.UserGroup.toString(),
                                SecurityTokenClassifications.Visitors.toString(),
                                SecurityTokenClassifications.Visitors.classificationDescription(),
                                system)
                        .map(tok -> append(t, tok)))
                .chain(t -> securityTokenService
                        .create(
                                session,
                                SecurityTokenClassifications.UserGroup.toString(),
                                SecurityTokenClassifications.Registered.toString(),
                                SecurityTokenClassifications.Registered.classificationDescription(),
                                system)
                        .map(tok -> append(t, tok)))
                .chain(t -> securityTokenService
                        .create(
                                session,
                                SecurityTokenClassifications.Application.toString(),
                                UserGroupSecurityTokenClassifications.Applications.toString(),
                                UserGroupSecurityTokenClassifications.Applications.classificationDescription(),
                                system)
                        .map(tok -> append(t, tok)))
                .chain(t -> securityTokenService
                        .create(
                                session,
                                UserGroupSecurityTokenClassifications.System.toString(),
                                UserGroupSecurityTokenClassifications.System.toString(),
                                UserGroupSecurityTokenClassifications.System.classificationDescription(),
                                system)
                        .map(tok -> append(t, tok)))
                .chain(t -> securityTokenService
                        .create(
                                session,
                                SecurityTokenClassifications.Plugin.toString(),
                                UserGroupSecurityTokenClassifications.Plugins.toString(),
                                UserGroupSecurityTokenClassifications.Plugins.classificationDescription(),
                                system)
                        .map(tok -> append(t, tok)))
                .chain(t -> securityTokenService
                        .create(
                                session,
                                UserGroupSecurityTokenClassifications.System.toString(),
                                "Activity Master System",
                                "Defines the activity master as a system",
                                system)
                        .map(tok -> append(t, tok)))
                .chain(tokens -> {
                    ISecurityToken<?, ?> everyoneToken = tokens[0];
                    ISecurityToken<?, ?> everywhereToken = tokens[1];
                    ISecurityToken<?, ?> administratorsToken = tokens[2];
                    ISecurityToken<?, ?> usersGuestsToken = tokens[3];
                    ISecurityToken<?, ?> usersGuestsVisitorsToken = tokens[4];
                    ISecurityToken<?, ?> usersGuestsRegisteredToken = tokens[5];
                    ISecurityToken<?, ?> applicationToken = tokens[6];
                    ISecurityToken<?, ?> systemsToken = tokens[7];
                    ISecurityToken<?, ?> pluginToken = tokens[8];
                    ISecurityToken<?, ?> activityMasterToken = tokens[9];

                    logProgress("Security Token Service", "Base Security Tokens", 11);

                    return classificationService
                                    .find(session, SecurityTokenClassifications.UserGroup, system)
                                    .chain(userGroupClass -> classificationService
                                            .find(session, SecurityTokenClassifications.Application, system)
                                            .map(applicationClass ->
                                                    new IClassification<?, ?>[] {userGroupClass, applicationClass}))
                                    .chain(classes -> classificationService
                                            .find(session, UserGroupSecurityTokenClassifications.System, system)
                                            .map(systemClass ->
                                                    new IClassification<?, ?>[] {classes[0], classes[1], systemClass}))
                                    .chain(classes -> classificationService
                                            .find(session, SecurityTokenClassifications.Plugin, system)
                                            .map(pluginClass -> new IClassification<?, ?>[] {
                                                classes[0], classes[1], classes[2], pluginClass
                                            }))
                            .chain(classes -> {
                                        IClassification<?, ?> userGroupClass = classes[0];
                                        IClassification<?, ?> applicationClass = classes[1];
                                        IClassification<?, ?> systemClass = classes[2];
                                        IClassification<?, ?> pluginClass = classes[3];

                                        return securityTokenService
                                                .link(session, rootToken, everyoneToken, userGroupClass)
                                                .chain(v1 -> securityTokenService.link(
                                                        session, rootToken, everywhereToken, userGroupClass))
                                                .chain(v1 -> securityTokenService.link(
                                                        session, everyoneToken, administratorsToken, userGroupClass))
                                                .chain(v1 -> securityTokenService.link(
                                                        session, everyoneToken, usersGuestsToken, userGroupClass))
                                                .chain(v1 -> securityTokenService.link(
                                                        session,
                                                        usersGuestsToken,
                                                        usersGuestsRegisteredToken,
                                                        userGroupClass))
                                                .chain(v1 -> securityTokenService.link(
                                                        session,
                                                        usersGuestsToken,
                                                        usersGuestsVisitorsToken,
                                                        userGroupClass))
                                                .chain(v1 -> securityTokenService.link(
                                                        session, rootToken, applicationToken, applicationClass))
                                                .chain(v1 -> securityTokenService.link(
                                                        session, rootToken, systemsToken, systemClass))
                                                .chain(v1 -> securityTokenService.link(
                                                        session, rootToken, pluginToken, pluginClass))
                                                .chain(v1 -> securityTokenService.link(
                                                        session, systemsToken, activityMasterToken, systemClass))
                                                .invoke(() -> {
                                                    log.info("✅ (stateless) All token links created successfully");
                                                    logProgress(
                                                            "Security Token Service",
                                                            "Security Hierarchy Confirmed",
                                                            11);
                                                })
                                                .chain(v1 -> createAccessGrantsSequentially(
                                                                session,
                                                                administratorsToken,
                                                                everyoneToken,
                                                                everywhereToken,
                                                                usersGuestsToken,
                                                                usersGuestsRegisteredToken,
                                                                usersGuestsVisitorsToken,
                                                                applicationToken,
                                                                systemsToken,
                                                                pluginToken,
                                                                rootToken,
                                                                system)
                                                        .chain(() -> system.addOrReuseClassification(
                                                                session,
                                                                SystemsClassifications.SystemIdentity,
                                                                activityMasterToken.getSecurityToken(),
                                                                system))
                                                        .invoke(() -> {
                                                            log.info(
                                                                    "✅ (stateless) All groups and folders created successfully");
                                                            logProgress(
                                                                    "Security Token Service",
                                                                    "Default Security Confirmed",
                                                                    37);
                                                        }));
                                    });
                });
    }

    /** Appends one element to an {@code ISecurityToken[]} (used to thread tokens through the stateless chain). */
    private static ISecurityToken<?, ?>[] append(ISecurityToken<?, ?>[] existing, ISecurityToken<?, ?> next) {
        ISecurityToken<?, ?>[] grown = java.util.Arrays.copyOf(existing, existing.length + 1);
        grown[existing.length] = next;
        return grown;
    }

    private Uni<Void> createAccessGrantsSequentially(
            Mutiny.StatelessSession session,
            ISecurityToken<?, ?> administratorsToken,
            ISecurityToken<?, ?> everyoneToken,
            ISecurityToken<?, ?> everywhereToken,
            ISecurityToken<?, ?> usersGuestsToken,
            ISecurityToken<?, ?> usersGuestsRegisteredToken,
            ISecurityToken<?, ?> usersGuestsVisitorsToken,
            ISecurityToken<?, ?> applicationToken,
            ISecurityToken<?, ?> systemsToken,
            ISecurityToken<?, ?> pluginToken,
            ISecurityToken<?, ?> rootToken,
            ISystems<?, ?> system) {
        return securityTokenService
                .grantAccessToToken(session, administratorsToken, rootToken, true, true, true, true, system)
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, administratorsToken, everyoneToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, administratorsToken, administratorsToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, administratorsToken, applicationToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, administratorsToken, everywhereToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, administratorsToken, usersGuestsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, administratorsToken, systemsToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, administratorsToken, pluginToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, rootToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, everyoneToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, administratorsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, applicationToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, everywhereToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, usersGuestsToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, systemsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, pluginToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, rootToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, everyoneToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, administratorsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, applicationToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, everywhereToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, usersGuestsToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, systemsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, pluginToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, rootToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, everyoneToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, administratorsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, applicationToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, everywhereToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, usersGuestsToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, systemsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, pluginToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, rootToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, everyoneToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, administratorsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, applicationToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, everywhereToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, systemsToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, pluginToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, usersGuestsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, usersGuestsRegisteredToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, usersGuestsVisitorsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, rootToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, everyoneToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, administratorsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, applicationToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, systemsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, everywhereToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, pluginToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, usersGuestsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, usersGuestsRegisteredToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, usersGuestsVisitorsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, rootToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, everyoneToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, administratorsToken, true, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, applicationToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, everywhereToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, systemsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, pluginToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, usersGuestsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, usersGuestsRegisteredToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, usersGuestsVisitorsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, rootToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, everyoneToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, administratorsToken, true, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, applicationToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, everywhereToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, systemsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, pluginToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, usersGuestsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, usersGuestsRegisteredToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, usersGuestsVisitorsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, rootToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, everyoneToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, administratorsToken, true, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, applicationToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, everywhereToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, systemsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, pluginToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, usersGuestsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, usersGuestsRegisteredToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, usersGuestsVisitorsToken, true, true, true, true, system));
    }

    private Uni<Void> applyDefaultsToNewEnterprise(
            Mutiny.StatelessSession session, IEnterprise<?, ?> enterprise, ISystems<?, ?> system) {
        log.info("🏢 (stateless) Applying security defaults for enterprise: '{}'", enterprise.getName());

        logProgress("Security Token Service", "Checking Default Security for all enterprise default items");
        logProgress("Security Token Service", "Starting basic security checks", 1);
        return securityTokenService
                .applyDefaultSecurityToTable(session, new ActiveFlag(), system)
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(session, new Systems(), system))
                .chain(v ->
                        securityTokenService.applyDefaultSecurityToTable(session, new SystemsXClassification(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, new ClassificationDataConcept(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(session, new Classification(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, new ClassificationXClassification(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, new InvolvedPartyIdentificationType(), system))
                .chain(v ->
                        securityTokenService.applyDefaultSecurityToTable(session, new InvolvedPartyNameType(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(session, new InvolvedPartyType(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, new InvolvedPartyOrganicType(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, new EnterpriseXClassification(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, (WarehouseCoreTable<?, ?, ?, ?>) enterprise, system))
                .invoke(() -> {
                    log.info("✅ (stateless) All enterprise security defaults applied successfully");
                    logProgress("Security Token Service", "Completed Checks", 1);
                });
    }

    private Uni<Void> createActivityMasterInvolvedParty(
            Mutiny.StatelessSession session, IEnterprise<?, ?> enterprise, ISystems<?, ?> system) {
        log.info("👤 (stateless) Creating ActivityMaster involved party for enterprise: '{}'", enterprise.getName());

        return IGuiceContext.get(SystemsSystem.class)
                .createInvolvedPartyForNewSystem(session, system)
                .replaceWithVoid();
    }

    private Uni<Void> applyDefaultsToNewEnterpriseAfterActivityMaster(
            Mutiny.StatelessSession session, IEnterprise<?, ?> enterprise, ISystems<?, ?> system) {
        log.info(
                "🏢 (stateless) Applying post-ActivityMaster security defaults for enterprise: '{}'",
                enterprise.getName());

        logProgress("Security Token Service", "Starting Involved Party Relationship checks", 1);
        return securityTokenService
                .applyDefaultSecurityToTable(session, new InvolvedParty(), system)
                .chain(v ->
                        securityTokenService.applyDefaultSecurityToTable(session, new InvolvedPartyOrganic(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, new InvolvedPartyNonOrganic(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, new InvolvedPartyXInvolvedPartyIdentificationType(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, new InvolvedPartyXClassification(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, new InvolvedPartyXInvolvedPartyNameType(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, new InvolvedPartyXInvolvedPartyType(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(session, new EventType(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(session, new ResourceItemType(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(session, new ArrangementType(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(session, new Arrangement(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, new ArrangementXArrangementType(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, new ArrangementXClassification(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, new ArrangementXResourceItem(), system))
                .chain(v -> securityTokenService.applyDefaultSecurityToTable(
                        session, new ArrangementXInvolvedParty(), system))
                .chain(v ->
                        securityTokenService.applyDefaultSecurityToTable(session, new ArrangementXProduct(), system))
                .invoke(() -> log.info("✅ (stateless) All post-ActivityMaster security defaults applied successfully"));
    }

    private Uni<Void> createGroupsAndFolders(
            Mutiny.StatelessSession session,
            IEnterprise<?, ?> enterprise,
            SecurityToken rootToken,
            ISystems<?, ?> system) {
        log.info(
                "👥 Creating groups and folders for enterprise: '{}' with session: {}",
                enterprise.getName(),
                session.hashCode());

        // Create all security tokens first
        List<Uni<SecurityToken>> tokenCreations = new ArrayList<>();

        tokenCreations.add(securityTokenService
                .create(
                        session,
                        SecurityTokenClassifications.UserGroup.toString(),
                        UserGroupSecurityTokenClassifications.Everyone.toString(),
                        UserGroupSecurityTokenClassifications.Everyone.classificationDescription(),
                        system)
                .map(token -> (SecurityToken) token));

        tokenCreations.add(securityTokenService
                .create(
                        session,
                        SecurityTokenClassifications.UserGroup.toString(),
                        UserGroupSecurityTokenClassifications.Everywhere.toString(),
                        UserGroupSecurityTokenClassifications.Everywhere.classificationDescription(),
                        system)
                .map(token -> (SecurityToken) token));

        tokenCreations.add(securityTokenService
                .create(
                        session,
                        SecurityTokenClassifications.UserGroup.toString(),
                        UserGroupSecurityTokenClassifications.Administrators.toString(),
                        UserGroupSecurityTokenClassifications.Administrators.classificationDescription(),
                        system)
                .map(token -> (SecurityToken) token));

        tokenCreations.add(securityTokenService
                .create(
                        session,
                        SecurityTokenClassifications.UserGroup.toString(),
                        SecurityTokenClassifications.Guests.toString(),
                        SecurityTokenClassifications.Guests.classificationDescription(),
                        system)
                .map(token -> (SecurityToken) token));

        tokenCreations.add(securityTokenService
                .create(
                        session,
                        SecurityTokenClassifications.UserGroup.toString(),
                        SecurityTokenClassifications.Visitors.toString(),
                        SecurityTokenClassifications.Visitors.classificationDescription(),
                        system)
                .map(token -> (SecurityToken) token));

        tokenCreations.add(securityTokenService
                .create(
                        session,
                        SecurityTokenClassifications.UserGroup.toString(),
                        SecurityTokenClassifications.Registered.toString(),
                        SecurityTokenClassifications.Registered.classificationDescription(),
                        system)
                .map(token -> (SecurityToken) token));

        tokenCreations.add(securityTokenService
                .create(
                        session,
                        SecurityTokenClassifications.Application.toString(),
                        UserGroupSecurityTokenClassifications.Applications.toString(),
                        UserGroupSecurityTokenClassifications.Applications.classificationDescription(),
                        system)
                .map(token -> (SecurityToken) token));

        tokenCreations.add(securityTokenService
                .create(
                        session,
                        UserGroupSecurityTokenClassifications.System.toString(),
                        UserGroupSecurityTokenClassifications.System.toString(),
                        UserGroupSecurityTokenClassifications.System.classificationDescription(),
                        system)
                .map(token -> (SecurityToken) token));

        tokenCreations.add(securityTokenService
                .create(
                        session,
                        SecurityTokenClassifications.Plugin.toString(),
                        UserGroupSecurityTokenClassifications.Plugins.toString(),
                        UserGroupSecurityTokenClassifications.Plugins.classificationDescription(),
                        system)
                .map(token -> (SecurityToken) token));

        tokenCreations.add(securityTokenService
                .create(
                        session,
                        UserGroupSecurityTokenClassifications.System.toString(),
                        "Activity Master System",
                        "Defines the activity master as a system",
                        system)
                .map(token -> (SecurityToken) token));

        log.info("🚀 Creating {} security tokens sequentially", tokenCreations.size());

        // Create tokens sequentially
        return tokenCreations
                .get(0) // everyoneToken
                .chain(everyoneToken -> tokenCreations.get(1).map(everywhereToken ->
                        new Object[] {everyoneToken, everywhereToken})) // everywhereToken
                .chain(tokens -> tokenCreations.get(2).map(administratorsToken ->
                        new Object[] {tokens[0], tokens[1], administratorsToken})) // administratorsToken
                .chain(tokens -> tokenCreations.get(3).map(usersGuestsToken ->
                        new Object[] {tokens[0], tokens[1], tokens[2], usersGuestsToken})) // usersGuestsToken
                .chain(tokens -> tokenCreations
                        .get(4)
                        .map(usersGuestsVisitorsToken ->
                                new Object[] {tokens[0], tokens[1], tokens[2], tokens[3], usersGuestsVisitorsToken
                                })) // usersGuestsVisitorsToken
                .chain(tokens -> tokenCreations
                        .get(5)
                        .map(usersGuestsRegisteredToken -> new Object[] {
                            tokens[0], tokens[1], tokens[2], tokens[3], tokens[4], usersGuestsRegisteredToken
                        })) // usersGuestsRegisteredToken
                .chain(tokens -> tokenCreations
                        .get(6)
                        .map(applicationToken -> new Object[] {
                            tokens[0], tokens[1], tokens[2], tokens[3], tokens[4], tokens[5], applicationToken
                        })) // applicationToken
                .chain(tokens -> tokenCreations.get(7).map(systemsToken -> new Object[] {
                    tokens[0], tokens[1], tokens[2], tokens[3], tokens[4], tokens[5], tokens[6], systemsToken
                })) // systemsToken
                .chain(tokens -> tokenCreations.get(8).map(pluginToken -> new Object[] {
                    tokens[0], tokens[1], tokens[2], tokens[3], tokens[4], tokens[5], tokens[6], tokens[7], pluginToken
                })) // pluginToken
                .chain(tokens -> tokenCreations.get(9).map(activityMasterToken -> new Object[] {
                    tokens[0],
                    tokens[1],
                    tokens[2],
                    tokens[3],
                    tokens[4],
                    tokens[5],
                    tokens[6],
                    tokens[7],
                    tokens[8],
                    activityMasterToken
                })) // activityMasterToken
                .chain(tokens -> {
                    // Extract all tokens from the array
                    SecurityToken everyoneToken = (SecurityToken) tokens[0];
                    SecurityToken everywhereToken = (SecurityToken) tokens[1];
                    SecurityToken administratorsToken = (SecurityToken) tokens[2];
                    SecurityToken usersGuestsToken = (SecurityToken) tokens[3];
                    SecurityToken usersGuestsVisitorsToken = (SecurityToken) tokens[4];
                    SecurityToken usersGuestsRegisteredToken = (SecurityToken) tokens[5];
                    SecurityToken applicationToken = (SecurityToken) tokens[6];
                    SecurityToken systemsToken = (SecurityToken) tokens[7];
                    SecurityToken pluginToken = (SecurityToken) tokens[8];
                    SecurityToken activityMasterToken = (SecurityToken) tokens[9];

                    logProgress("Security Token Service", "Base Security Tokens", 11);

                    // Add classification to the activity master system
                    return system.addOrReuseClassification(
                                    session,
                                    SystemsClassifications.SystemIdentity,
                                    activityMasterToken.getSecurityToken(),
                                    system)
                            .onItem()
                            .invoke(result -> log.debug(
                                    "✅ Added classification to activity master system: {}",
                                    SystemsClassifications.SystemIdentity))
                            .onFailure()
                            .invoke(error -> log.error(
                                    "❌ Error adding classification to activity master system: {}",
                                    error.getMessage(),
                                    error))
                            .chain(v -> {
                                // Get all the required classifications sequentially
                                log.info("🔍 Retrieving classifications sequentially");
                                return classificationService
                                        .find(session, SecurityTokenClassifications.UserGroup, system)
                                        .chain(userGroupClass -> classificationService
                                                .find(session, SecurityTokenClassifications.Application, system)
                                                .map(applicationClass ->
                                                        new Object[] {userGroupClass, applicationClass}))
                                        .chain(classes -> classificationService
                                                .find(session, UserGroupSecurityTokenClassifications.System, system)
                                                .map(systemClass -> new Object[] {classes[0], classes[1], systemClass}))
                                        .chain(classes -> classificationService
                                                .find(session, SecurityTokenClassifications.Plugin, system)
                                                .map(pluginClass ->
                                                        new Object[] {classes[0], classes[1], classes[2], pluginClass}))
                                        .chain(classes -> {
                                            IClassification<?, ?> userGroupClass = (IClassification<?, ?>) classes[0];
                                            IClassification<?, ?> applicationClass = (IClassification<?, ?>) classes[1];
                                            IClassification<?, ?> systemClass = (IClassification<?, ?>) classes[2];
                                            IClassification<?, ?> pluginClass = (IClassification<?, ?>) classes[3];

                                            // Now create all the links sequentially
                                            log.info("🔗 Creating token links sequentially");

                                            // Link tokens with their classifications sequentially
                                            return securityTokenService
                                                    .link(session, rootToken, everyoneToken, userGroupClass)
                                                    .chain(v1 -> securityTokenService.link(
                                                            session, rootToken, everywhereToken, userGroupClass))
                                                    .chain(v1 -> securityTokenService.link(
                                                            session,
                                                            everyoneToken,
                                                            administratorsToken,
                                                            userGroupClass))
                                                    .chain(v1 -> securityTokenService.link(
                                                            session, everyoneToken, usersGuestsToken, userGroupClass))
                                                    .chain(v1 -> securityTokenService.link(
                                                            session,
                                                            usersGuestsToken,
                                                            usersGuestsRegisteredToken,
                                                            userGroupClass))
                                                    .chain(v1 -> securityTokenService.link(
                                                            session,
                                                            usersGuestsToken,
                                                            usersGuestsVisitorsToken,
                                                            userGroupClass))
                                                    .chain(v1 -> securityTokenService.link(
                                                            session, rootToken, applicationToken, applicationClass))
                                                    .chain(v1 -> securityTokenService.link(
                                                            session, rootToken, systemsToken, systemClass))
                                                    .chain(v1 -> securityTokenService.link(
                                                            session, rootToken, pluginToken, pluginClass))
                                                    .chain(v1 -> securityTokenService.link(
                                                            session, systemsToken, activityMasterToken, systemClass))
                                                    .onItem()
                                                    .invoke(() -> {
                                                        log.info("✅ All token links created successfully");
                                                        logProgress(
                                                                "Security Token Service",
                                                                "Security Hierarchy Confirmed",
                                                                11);
                                                    })
                                                    .chain(v1 -> {
                                                        // Now create all the access grants sequentially
                                                        log.info("🔐 Creating access grants sequentially");

                                                        return createAccessGrantsSequentially(
                                                                        session,
                                                                        administratorsToken,
                                                                        everyoneToken,
                                                                        everywhereToken,
                                                                        usersGuestsToken,
                                                                        usersGuestsRegisteredToken,
                                                                        usersGuestsVisitorsToken,
                                                                        applicationToken,
                                                                        systemsToken,
                                                                        pluginToken,
                                                                        rootToken,
                                                                        system)
                                                                .onItem()
                                                                .invoke(() -> {
                                                                    log.info(
                                                                            "✅ All groups and folders created successfully");
                                                                    logProgress(
                                                                            "Security Token Service",
                                                                            "Default Security Confirmed",
                                                                            37);
                                                                })
                                                                .onFailure()
                                                                .invoke(error -> log.error(
                                                                        "❌ Error creating access grants: {}",
                                                                        error.getMessage(),
                                                                        error));
                                                    });
                                        });
                            });
                });
    }

    private Uni<Void> createAccessGrantsSequentially(
            Mutiny.StatelessSession session,
            SecurityToken administratorsToken,
            SecurityToken everyoneToken,
            SecurityToken everywhereToken,
            SecurityToken usersGuestsToken,
            SecurityToken usersGuestsRegisteredToken,
            SecurityToken usersGuestsVisitorsToken,
            SecurityToken applicationToken,
            SecurityToken systemsToken,
            SecurityToken pluginToken,
            SecurityToken rootToken,
            ISystems<?, ?> system) {
        // Chain all access grant operations sequentially
        // Start with administratorsToken operations
        return securityTokenService
                .grantAccessToToken(session, administratorsToken, rootToken, true, true, true, true, system)
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, administratorsToken, everyoneToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, administratorsToken, administratorsToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, administratorsToken, applicationToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, administratorsToken, everywhereToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, administratorsToken, usersGuestsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, administratorsToken, systemsToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, administratorsToken, pluginToken, true, true, false, true, system))

                // usersGuestsToken operations
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, rootToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, everyoneToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, administratorsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, applicationToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, everywhereToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, usersGuestsToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, systemsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsToken, pluginToken, false, false, false, false, system))

                // usersGuestsRegisteredToken operations
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, rootToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, everyoneToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, administratorsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, applicationToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, everywhereToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, usersGuestsToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, systemsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsRegisteredToken, pluginToken, false, false, false, false, system))

                // usersGuestsVisitorsToken operations
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, rootToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, everyoneToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, administratorsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, applicationToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, everywhereToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, usersGuestsToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, systemsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, usersGuestsVisitorsToken, pluginToken, false, false, false, false, system))

                // everyoneToken operations
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, rootToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, everyoneToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, administratorsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, applicationToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, everywhereToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, systemsToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, pluginToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, usersGuestsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, usersGuestsRegisteredToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everyoneToken, usersGuestsVisitorsToken, false, false, false, false, system))

                // everywhereToken operations
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, rootToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, everyoneToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, administratorsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, applicationToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, systemsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, everywhereToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, pluginToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, usersGuestsToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, usersGuestsRegisteredToken, false, false, false, false, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, everywhereToken, usersGuestsVisitorsToken, false, false, false, false, system))

                // applicationToken operations
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, rootToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, everyoneToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, administratorsToken, true, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, applicationToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, everywhereToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, systemsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, pluginToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, usersGuestsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, usersGuestsRegisteredToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, applicationToken, usersGuestsVisitorsToken, true, true, true, true, system))

                // systemsToken operations
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, rootToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, everyoneToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, administratorsToken, true, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, applicationToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, everywhereToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, systemsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, pluginToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, usersGuestsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, usersGuestsRegisteredToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, systemsToken, usersGuestsVisitorsToken, true, true, true, true, system))

                // pluginToken operations
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, rootToken, false, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, everyoneToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, administratorsToken, true, false, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, applicationToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, everywhereToken, true, true, false, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, systemsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, pluginToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, usersGuestsToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, usersGuestsRegisteredToken, true, true, true, true, system))
                .chain(v -> securityTokenService.grantAccessToToken(
                        session, pluginToken, usersGuestsVisitorsToken, true, true, true, true, system));
    }

    /**
     * Resolves the shared default-security context (canonical group/folder tokens + enterprise +
     * active flag) <em>once</em> per install and caches it. Every record across every table gets the
     * same set of grants, so there is no need to re-query these for each table.
     */
    private Uni<DefaultSecurityContext> resolveDefaultSecurityContext(
            Mutiny.StatelessSession session, ISystems<?, ?> system, UUID... identityToken) {
        if (defaultSecurityContext != null) {
            return Uni.createFrom().item(defaultSecurityContext);
        }
        Map<String, ISecurityToken<?, ?>> tokens = new LinkedHashMap<>();
        return securityTokenService
                .getAdministratorsFolder(session, system, identityToken)
                .invoke(t -> tokens.put(IWarehouseCoreTable.SECURITY_ADMINISTRATORS, t))
                .chain(() -> securityTokenService
                        .getEveryoneGroup(session, system, identityToken)
                        .invoke(t -> tokens.put(IWarehouseCoreTable.SECURITY_EVERYONE, t)))
                .chain(() -> securityTokenService
                        .getEverywhereGroup(session, system, identityToken)
                        .invoke(t -> tokens.put(IWarehouseCoreTable.SECURITY_EVERYWHERE, t)))
                .chain(() -> securityTokenService
                        .getSystemsFolder(session, system, identityToken)
                        .invoke(t -> tokens.put(IWarehouseCoreTable.SECURITY_SYSTEMS, t)))
                .chain(() -> securityTokenService
                        .getApplicationsFolder(session, system, identityToken)
                        .invoke(t -> tokens.put(IWarehouseCoreTable.SECURITY_APPLICATIONS, t)))
                .chain(() -> securityTokenService
                        .getPluginsFolder(session, system, identityToken)
                        .invoke(t -> tokens.put(IWarehouseCoreTable.SECURITY_PLUGINS, t)))
                .chain(() -> securityTokenService
                        .getGuestsFolder(session, system, identityToken)
                        .invoke(t -> tokens.put(IWarehouseCoreTable.SECURITY_GUESTS, t)))
                .map(ignored -> {
                    IEnterprise<?, ?> enterprise = system.getEnterprise();
                    IActiveFlag<?, ?> activeFlag = ((Systems) system).getActiveFlagID();
                    defaultSecurityContext = new DefaultSecurityContext(tokens, enterprise, activeFlag);
                    log.debug(
                            "🔐 Resolved {} default-security tokens for system '{}'", tokens.size(), system.getName());
                    return defaultSecurityContext;
                });
    }

    /**
     * Default-security creation for every row in {@code table}, written as <strong>batched inserts on a
     * {@link Mutiny.StatelessSession}</strong>. This is the production default: the shared context is
     * resolved once, rows already carrying security are skipped (idempotent re-installs), and the
     * remaining inserts are issued on a stateless session whose persistence context never grows — so an
     * exhaustive number of records no longer makes the install crawl.
     * <p>
     * The {@link com.guicedee.activitymaster.fsdm.client.services.administration.ActivityMasterConfiguration#isSecurityEnabled()
     * security-enabled flag} is enforced by the underlying stateless batch mechanism
     * ({@link WarehouseCoreTable#createDefaultSecurity(Mutiny.StatelessSession, ISystems, com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise, com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.activeflag.IActiveFlag, java.util.Map, java.util.UUID...)}),
     * not here: the install deliberately disables the flag for read-enforcement during bootstrap, while
     * the stateless inserts run in their own (scope-free) transaction where the flag falls back to its
     * secure-by-default {@code true} state — so install always provisions default security.
     */
    private Uni<Void> createDefaultSecurityForTableReactive(
            Mutiny.StatelessSession session,
            WarehouseCoreTable<?, ?, ?, ?> table,
            ISystems<?, ?> system,
            java.util.UUID... identityToken) {
        log.debug(
                "🔐 Creating reactive (batched/stateless) security for table: {}",
                table.getClass().getSimpleName());

        return resolveDefaultSecurityContext(session, system, identityToken)
                .chain(ctx -> table.builder(session)
                        .inDateRange()
                        .getAll()
                        .onItem()
                        .invoke(items -> log.debug(
                                "Found {} items to evaluate for security on {}",
                                items.size(),
                                table.getClass().getSimpleName()))
                        .chain(items -> {
                            if (items.isEmpty()) {
                                log.debug(
                                        "✅ No security operations needed for {}",
                                        table.getClass().getSimpleName());
                                return Uni.createFrom().voidItem();
                            }

                            // Idempotency gate: only rows that do not yet have any default security are
                            // (re)created. Insert missing grants in the batch below.
                            List<IWarehouseCoreTable<?, ?, ?, ?>> pending = new ArrayList<>();
                            Uni<Void> gate = Uni.createFrom().voidItem();
                            for (Object next : items) {
                                final IWarehouseCoreTable<?, ?, ?, ?> item = (IWarehouseCoreTable<?, ?, ?, ?>) next;
                                gate = gate.chain(() -> item.hasDefaultSecurity(session)
                                        .invoke(exists -> {
                                            if (!exists) {
                                                pending.add(item);
                                            }
                                        })
                                        .replaceWithVoid());
                            }

                            return gate.chain(() -> {
                                if (pending.isEmpty()) {
                                    log.debug(
                                            "✅ All {} {} rows already have default security",
                                            items.size(),
                                            table.getClass().getSimpleName());
                                    return Uni.createFrom().voidItem();
                                }
                                logProgress(
                                        "Security Token Service",
                                        "Batch securing " + pending.size() + " - "
                                                + table.getClass().getSimpleName(),
                                        0);

                                // Write every pending row's default security in ONE stateless transaction.
                                return sessionFactory
                                        .withStatelessTransaction(statelessSession -> {
                                            Uni<Long> chain = Uni.createFrom().item(0L);
                                            for (IWarehouseCoreTable<?, ?, ?, ?> item : pending) {
                                                chain = chain.chain(runningTotal -> item.createDefaultSecurity(
                                                                statelessSession,
                                                                system,
                                                                ctx.enterprise(),
                                                                ctx.activeFlag(),
                                                                ctx.tokens(),
                                                                identityToken)
                                                        .map(perRecord -> runningTotal + perRecord));
                                            }
                                            return chain;
                                        })
                                        .onItem()
                                        .invoke(inserted -> log.debug(
                                                "✅ Batched {} default-security rows across {} {} records",
                                                inserted,
                                                pending.size(),
                                                table.getClass().getSimpleName()))
                                        .onFailure()
                                        .invoke(error -> log.error(
                                                "❌ Error creating default security for {}: {}",
                                                table.getClass().getSimpleName(),
                                                error.getMessage(),
                                                error))
                                        .replaceWithVoid();
                            });
                        }));
    }

    @Override
    public Uni<Void> postStartup(Mutiny.StatelessSession session, IEnterprise<?, ?> enterprise) {
        log.info("Starting reactive postStartup for Security Token System");

        // Only absent registration data is recoverable. Repair once on the caller's session,
        // then read the identity back; a failed repair must still fail startup.
        return systemsService
                .findSystem(session, enterprise, getSystemName())
                .onItem()
                .ifNull()
                .failWith(() -> new NoResultException("System not found: " + getSystemName()))
                .chain(system -> verifyStartupIdentity(session, system))
                .onFailure(NoResultException.class)
                .recoverWithUni(missing -> {
                    log.warn(
                            "Repairing missing registration or identity for system '{}' in enterprise '{}'",
                            getSystemName(),
                            enterprise.getName());
                    return registerSystem(session, enterprise)
                            .chain(system -> verifyStartupIdentity(session, system))
                            .invoke(() -> log.info(
                                    "Recovered security system startup for enterprise '{}'", enterprise.getName()));
                })
                .onFailure()
                .invoke(error ->
                        log.error("Security system startup failed for enterprise '{}'", enterprise.getName(), error));
    }

    private Uni<Void> verifyStartupIdentity(Mutiny.StatelessSession session, ISystems<?, ?> system) {
        return systemsService
                .getSecurityIdentityToken(session, system)
                .onItem()
                .ifNull()
                .failWith(() -> new NoResultException("Security token not found for system: " + system.getName()))
                .invoke(() -> log.debug("Verified security identity for system: {}", system.getName()))
                .replaceWithVoid();
    }

    @Override
    public int totalTasks() {
        return 190;
    }

    @Override
    public Integer sortOrder() {
        return Integer.MIN_VALUE + 6;
    }

    @Override
    public String getSystemName() {
        return SecurityTokenSystemName;
    }

    @Override
    public String getSystemDescription() {
        return "The system for managing Security Tokens";
    }
}
