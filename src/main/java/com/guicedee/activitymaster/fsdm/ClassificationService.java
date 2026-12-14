package com.guicedee.activitymaster.fsdm;

/**
 * Reactivity Migration Checklist:
 * <p>
 * [✓] One action per Mutiny.StatelessSession at a time
 * - All operations on a session are sequential
 * - No parallel operations on the same session
 * <p>
 * [✓] Pass Mutiny.StatelessSession through the chain
 * - All methods accept session as parameter
 * - Session is passed to all dependent operations
 * <p>
 * [✓] No await() usage
 * - Using reactive chains instead of blocking operations
 * <p>
 * [✓] Synchronous execution of reactive chains
 * - All reactive chains execute synchronously
 * - createDefaultSecurity is properly chained with error handling
 * <p>
 * [✓] No parallel operations on a session
 * - Not using Uni.combine().all().unis() with operations that share the same session
 * <p>
 * [✓] No session/transaction creation in libraries
 * - Sessions are passed in from the caller
 * - No sessionFactory.withTransaction() in methods
 * <p>
 * See ReactivityMigrationGuide.md for more details on these rules.
 */
import com.entityassist.enumerations.Operand;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.guicedee.activitymaster.fsdm.client.services.IActiveFlagService;
import com.guicedee.activitymaster.fsdm.client.services.IClassificationService;
import com.guicedee.activitymaster.fsdm.client.services.ISecurityTokenService;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.classifications.IClassification;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.systems.ISystems;
import com.guicedee.activitymaster.fsdm.client.services.classifications.EnterpriseClassificationDataConcepts;
import com.guicedee.activitymaster.fsdm.db.entities.activeflag.ActiveFlag;
import com.guicedee.activitymaster.fsdm.db.entities.classifications.Classification;
import com.guicedee.activitymaster.fsdm.db.entities.classifications.ClassificationDataConcept;
import com.guicedee.activitymaster.fsdm.db.entities.classifications.Classification_;
import com.guicedee.activitymaster.fsdm.db.entities.classifications.builders.ClassificationQueryBuilder;
import com.guicedee.client.IGuiceContext;
import io.smallrye.mutiny.Uni;
import jakarta.validation.constraints.NotNull;
import lombok.extern.log4j.Log4j2;
import org.hibernate.reactive.mutiny.Mutiny;

import javax.cache.annotation.CacheKey;
import javax.cache.annotation.CacheResult;
import java.util.UUID;

import static com.guicedee.activitymaster.fsdm.client.services.classifications.DefaultClassifications.HierarchyTypeClassification;
import static com.guicedee.activitymaster.fsdm.client.services.classifications.DefaultClassifications.NoClassification;
import static com.guicedee.activitymaster.fsdm.client.services.classifications.SecurityTokenClassifications.Identity;

@Log4j2
@Singleton
public class ClassificationService implements IClassificationService<ClassificationService> {

    @Inject
    private ClassificationsDataConceptService dataConceptService;

    public IClassification<?, ?> get() {
        return new Classification();
    }

    @Override
    public Uni<IClassification<?, ?>> create(
            Mutiny.StatelessSession session,
            String name,
            String description,
            EnterpriseClassificationDataConcepts concept,
            ISystems<?, ?> system,
            Integer sequenceOrder,
            String parentName,
            UUID... identityToken) {
        // No parent supplied → create the classification unparented. (A null/blank parentName must NOT be
        // looked up — find(session, null, …) matches no row and throws NoResultException; this is exactly
        // the path ProfileMasterInstall hits when provisioning top-level attribute classifications.)
        if (parentName == null || parentName.isBlank()) {
            return create(
                    session,
                    name,
                    description,
                    concept,
                    system,
                    sequenceOrder,
                    (IClassification<?, ?>) null,
                    identityToken);
        }
        return find(session, parentName, system, identityToken)
                .chain(classification -> create(
                        session, name, description, concept, system, sequenceOrder, classification, identityToken));
    }

    @Override
    public Uni<IClassification<?, ?>> create(
            Mutiny.StatelessSession session, String name, ISystems<?, ?> system, UUID... identityToken) {
        return create(session, name, name, null, system, 0, identityToken);
    }

    @Override
    public Uni<IClassification<?, ?>> create(
            Mutiny.StatelessSession session,
            String name,
            String description,
            EnterpriseClassificationDataConcepts conceptName,
            ISystems<?, ?> system,
            Integer sequenceNumber,
            UUID... identityToken) {
        return create(
                session,
                name,
                description,
                conceptName,
                system,
                sequenceNumber,
                (IClassification<?, ?>) null,
                identityToken);
    }

    private Uni<IClassification<?, ?>> createWithSecurity(
            Mutiny.StatelessSession session,
            String name,
            String description,
            EnterpriseClassificationDataConcepts conceptName,
            ISystems<?, ?> system,
            Integer sequenceNumber,
            IClassification<?, ?> parent,
            java.util.function.Function<Classification, Uni<?>> securityFn,
            UUID... identityToken) {

        log.trace(
                "🚀 Creating new classification: '{}' for system: '{}' with session: {}",
                name,
                system.getName(),
                session.hashCode());

        var enterprise = system.getEnterprise();

        log.trace(
                "📝 Classification details - Name: '{}', Description: '{}', System ID: {}, Session: {}",
                name,
                description,
                system.getId(),
                session.hashCode());

        Uni<
                        com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.classifications
                                        .IClassificationDataConcept<
                                ?, ?>>
                dataConceptUni;
        if (conceptName != null) {
            log.trace(
                    "📋 Finding data concept: '{}' for system: '{}' with session: {}",
                    conceptName,
                    system.getName(),
                    session.hashCode());
            dataConceptUni = dataConceptService.find(session, conceptName, system, identityToken);
        } else {
            log.trace(
                    "📋 Finding default 'NoClassification' data concept for system: '{}' with session: {}",
                    system.getName(),
                    session.hashCode());
            dataConceptUni = dataConceptService.find(session, "NoClassification", system, identityToken);
        }

        log.trace("🔍 Checking if classification '{}' already exists with session: {}", name, session.hashCode());
        return find(session, name, conceptName, system, identityToken)
                .onItem()
                .invoke(existing -> log.trace(
                        "✅ Found existing classification: '{}' with ID: {}", existing.getName(), existing.getId()))
                .onFailure(failureToRecover ->
                        !com.guicedee.activitymaster.fsdm.client.services.SessionUtils.isSerializationFailure(
                                (Throwable) failureToRecover))
                .recoverWithUni(error -> {
                    log.info("📋 Classification '{}' not found, creating new one", name);

                    Classification rootCl = new Classification();
                    rootCl.setName(name);
                    rootCl.setDescription(description);
                    rootCl.setClassificationSequenceNumber(sequenceNumber == null ? 1 : sequenceNumber);
                    rootCl.setSystemID(system);
                    rootCl.setOriginalSourceSystemID(system.getId());
                    rootCl.setOriginalSourceSystemUniqueID(UUID.fromString("00000000-0000-0000-0000-000000000000"));
                    rootCl.setEnterpriseID(enterprise);

                    IActiveFlagService<?> acService = IGuiceContext.get(IActiveFlagService.class);

                    return dataConceptUni
                            .onItem()
                            .invoke(dataConcept -> log.trace("✅ Data concept retrieved for classification '{}'", name))
                            .onFailure()
                            .invoke(dataConceptError -> log.error(
                                    "❌ Failed to retrieve data concept for classification '{}': {}",
                                    name,
                                    dataConceptError.getMessage(),
                                    dataConceptError))
                            .chain(dataConcept -> {
                                if (dataConcept instanceof ClassificationDataConcept cdc) {
                                    rootCl.setConcept(cdc);
                                    log.debug("🔗 Linked data concept to classification '{}'", name);
                                } else {
                                    log.warn(
                                            "⚠️ DataConcept is not an instance of ClassificationDataConcept: {}",
                                            dataConcept.getClass().getName());
                                }

                                log.trace(
                                        "📋 Retrieving active flag for enterprise: '{}' with session: {}",
                                        enterprise.getName(),
                                        session.hashCode());
                                return acService.getActiveFlag(session, enterprise, identityToken);
                            })
                            .onItem()
                            .invoke(activeFlag -> log.trace("✅ Active flag retrieved: {}", activeFlag.getId()))
                            .onFailure()
                            .invoke(activeFlagError -> log.error(
                                    "❌ Failed to retrieve active flag for enterprise '{}': {}",
                                    enterprise.getName(),
                                    activeFlagError.getMessage(),
                                    activeFlagError))
                            .chain(activeFlag -> {
                                rootCl.setActiveFlagID(activeFlag);
                                log.trace("🔗 Linked active flag to classification '{}'", name);
                                log.trace(
                                        "💾 Persisting classification '{}' to database using session: {}",
                                        name,
                                        session.hashCode());
                                return rootCl.builder(session).persist(rootCl);
                            })
                            .onItem()
                            .invoke(persisted -> log.trace(
                                    "✅ Classification '{}' successfully persisted with ID: {}",
                                    name,
                                    persisted.getId()))
                            .onFailure()
                            .invoke(persistError -> log.error(
                                    "❌ Failed to persist classification '{}': {}",
                                    name,
                                    persistError.getMessage(),
                                    persistError))
                            .chain(persisted -> {
                                log.trace("🔐 Starting security creation for classification '{}'", name);
                                return securityFn
                                        .apply(rootCl)
                                        .onItem()
                                        .invoke(result -> log.trace(
                                                "🛡️ Security setup completed successfully for classification '{}'",
                                                name))
                                        .onFailure(failureToRecover -> !com.guicedee.activitymaster.fsdm.client.services
                                                .SessionUtils.isSerializationFailure((Throwable) failureToRecover))
                                        .recoverWithItem(securityError -> {
                                            log.warn(
                                                    "⚠️ Security creation failed for classification '{}': {}",
                                                    name,
                                                    securityError.getMessage());
                                            return null;
                                        })
                                        .chain(securityResult -> {
                                            if (parent != null
                                                    && !NoClassification.toString()
                                                            .equals(name)) {
                                                log.trace(
                                                        "👶 Setting up parent-child relationship for classification '{}' with parent '{}'",
                                                        name,
                                                        parent.getName());
                                                return find(session, parent.getName(), system, identityToken)
                                                        .onFailure(failureToRecover -> !com.guicedee.activitymaster.fsdm
                                                                .client.services.SessionUtils.isSerializationFailure(
                                                                (Throwable) failureToRecover))
                                                        .recoverWithItem(e -> {
                                                            log.warn(
                                                                    "⚠️ Error finding parent classification '{}': {}",
                                                                    parent.getName(),
                                                                    e.getMessage());
                                                            return null;
                                                        })
                                                        .chain(foundParent -> {
                                                            if (foundParent != null) {
                                                                log.trace(
                                                                        "✅ Found parent classification: '{}'",
                                                                        parent.getName());
                                                                try {
                                                                    @SuppressWarnings("unchecked")
                                                                    IClassification<
                                                                                    Classification,
                                                                                    ClassificationQueryBuilder>
                                                                            pp =
                                                                                    (IClassification<
                                                                                                    Classification,
                                                                                                    ClassificationQueryBuilder>)
                                                                                            foundParent;
                                                                    return pp.addChild(
                                                                                    session,
                                                                                    rootCl,
                                                                                    NoClassification.toString(),
                                                                                    null,
                                                                                    system,
                                                                                    identityToken)
                                                                            .onItem()
                                                                            .invoke(v -> log.trace(
                                                                                    "🔗 Added classification '{}' as child to parent '{}'",
                                                                                    name,
                                                                                    parent.getName()))
                                                                            .onFailure()
                                                                            .invoke(e -> log.warn(
                                                                                    "⚠️ Error adding child to parent: {}",
                                                                                    e.getMessage(),
                                                                                    e))
                                                                            .replaceWith(
                                                                                    (IClassification<?, ?>) rootCl);
                                                                } catch (Exception e) {
                                                                    log.warn(
                                                                            "⚠️ Error adding child to parent: {}",
                                                                            e.getMessage(),
                                                                            e);
                                                                }
                                                            }
                                                            log.info(
                                                                    "🎉 Classification '{}' creation completed successfully",
                                                                    name);
                                                            return Uni.createFrom()
                                                                    .item((IClassification<?, ?>) rootCl);
                                                        });
                                            } else {
                                                log.info(
                                                        "🎉 Classification '{}' creation completed successfully", name);
                                                return Uni.createFrom().item((IClassification<?, ?>) rootCl);
                                            }
                                        });
                            });
                });
    }

    // @CacheResult(cacheName = "ClassificationFindWithSimpleString")

    // @CacheResult(cacheName = "ClassificationFindWithSimpleStringWithConceptValue")
    @Override
    @SuppressWarnings("unchecked")
    public Uni<IClassification<?, ?>> find(
            Mutiny.StatelessSession session,
            String name,
            EnterpriseClassificationDataConcepts concept,
            ISystems<?, ?> system,
            UUID... identityToken) {
        return findInConcept(
                session, name, concept == null ? null : concept.classificationValue(), system, identityToken);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Uni<IClassification<?, ?>> findInConcept(
            Mutiny.StatelessSession session,
            String name,
            String conceptName,
            ISystems<?, ?> system,
            UUID... identityToken) {
        log.trace(
                "🔍 Finding classification '{}' with concept: '{}' for system: '{}' with session: {}",
                name,
                conceptName != null ? conceptName : "null",
                system.getName(),
                session.hashCode());

        var enterprise = system.getEnterprise();

        if (conceptName != null) {
            return dataConceptService
                    .find(session, conceptName, system, identityToken)
                    .chain(dc -> new Classification()
                            .builder(session)
                            .withEnterprise(enterprise)
                            .withName(name)
                            .where(Classification_.concept, Operand.Equals, (ClassificationDataConcept) dc)
                            .inActiveRange()
                            .inDateRange()
                            .selectColumn(Classification_.id)
                            .selectColumn(Classification_.name)
                            .selectColumn(Classification_.description)
                            .selectColumn(Classification_.classificationSequenceNumber)
                            .get(Object[].class)
                            .map(row -> {
                                Classification prepped = new Classification(
                                        (UUID) row[0], (String) row[1], (String) row[2], ((Number) row[3]).intValue());
                                prepped.setEnterpriseID(enterprise);
                                prepped.setConcept((ClassificationDataConcept) dc);
                                prepped.setFake(false);
                                return (IClassification<?, ?>) prepped;
                            }));
        } else {
            return find(session, name, system, identityToken);
        }
    }

    // @CacheResult(cacheName = "IdentityTypeClassification")
    // ---------------------------------------------------------------------------------------------
    // Stateless "fetch ids/scalars + prep" resolvers. Classification is @Cacheable with an eager
    // @ManyToOne concept, so the managed entity cannot be hydrated on a Mutiny.StatelessSession.
    // These project the row's OWN scalar columns (id, name, description, classificationSequenceNumber)
    // — a scalar multiselect, never an entity result — and build a fresh DETACHED Classification from
    // its 4-arg constructor, wiring the enterprise reference from system.getEnterprise() (already in
    // hand). The eager concept association is intentionally left null.
    // ---------------------------------------------------------------------------------------------

    @Override
    // Transaction-local lookups must not publish rolled-back or expired classifications.
    public Uni<IClassification<?, ?>> find(
            Mutiny.StatelessSession session,
            @CacheKey String name,
            @CacheKey ISystems<?, ?> system,
            UUID... identityToken) {
        var enterprise = system.getEnterprise();
        return new Classification()
                .builder(session)
                .withEnterprise(enterprise)
                .withName(name)
                .inActiveRange()
                .inDateRange()
                .selectColumn(Classification_.id)
                .selectColumn(Classification_.name)
                .selectColumn(Classification_.description)
                .selectColumn(Classification_.classificationSequenceNumber)
                .get(Object[].class)
                .map(row -> {
                    Classification prepped = new Classification(
                            (UUID) row[0], (String) row[1], (String) row[2], ((Number) row[3]).intValue());
                    prepped.setEnterpriseID(enterprise);
                    prepped.setFake(false);
                    return (IClassification<?, ?>) prepped;
                });
    }

    @Override
    @CacheResult(cacheName = "ClassificationFindByIdStateless")
    public Uni<IClassification<?, ?>> find(
            Mutiny.StatelessSession session,
            @CacheKey UUID id,
            @CacheKey ISystems<?, ?> system,
            UUID... identityToken) {
        if (id == null) {
            return Uni.createFrom().failure(new IllegalArgumentException("Classification id cannot be null"));
        }
        return new Classification()
                .builder(session)
                .find(id)
                .selectColumn(Classification_.id)
                .selectColumn(Classification_.name)
                .selectColumn(Classification_.description)
                .selectColumn(Classification_.classificationSequenceNumber)
                .get(Object[].class)
                .map(row -> {
                    Classification prepped = new Classification(
                            (UUID) row[0], (String) row[1], (String) row[2], ((Number) row[3]).intValue());
                    if (system != null) {
                        prepped.setSystemID(system);
                        prepped.setEnterpriseID(system.getEnterprise());
                    }
                    prepped.setFake(false);
                    return (IClassification<?, ?>) prepped;
                });
    }

    @Override
    @CacheResult(cacheName = "HierarchyTypeClassificationStateless")
    public Uni<IClassification<?, ?>> getHierarchyType(
            Mutiny.StatelessSession session, @CacheKey ISystems<?, ?> system, UUID... identityToken) {
        return findReferenceType(session, HierarchyTypeClassification.toString(), system, identityToken);
    }

    @Override
    @CacheResult(cacheName = "NoClassificationStateless")
    public Uni<IClassification<?, ?>> getNoClassification(
            Mutiny.StatelessSession session, @CacheKey ISystems<?, ?> system, UUID... identityToken) {
        return findReferenceType(session, NoClassification.toString(), system, identityToken);
    }

    @Override
    @CacheResult(cacheName = "IdentityTypeClassificationStateless")
    public Uni<IClassification<?, ?>> getIdentityType(
            Mutiny.StatelessSession session, @CacheKey ISystems<?, ?> system, UUID... identityToken) {
        return findReferenceType(session, Identity.name(), system, identityToken);
    }

    /**
     * Reference-type helpers are themselves JCache-backed; this keeps the lookup body simple while avoiding
     * a manual cache map.
     */
    private Uni<IClassification<?, ?>> findReferenceType(
            Mutiny.StatelessSession session, String name, ISystems<?, ?> system, UUID... identityToken) {
        return find(session, name, system, identityToken);
    }

    /**
     * Stateless, end-to-end classification create — the write counterpart that lets a system's
     * {@code createDefaults} run entirely on a {@link Mutiny.StatelessSession}. Idempotent: returns the
     * existing (prepped) classification if present; otherwise inserts a new row and provisions its default
     * security, all on the supplied stateless session. It composes the stateless building blocks:
     * <ul>
     *   <li>prepped {@link #find(Mutiny.StatelessSession, String, ISystems, UUID...)} existence check;</li>
     *   <li>prepped data-concept + active-flag FK references (no eager-association hydration);</li>
     *   <li>a stateless {@code insert} of the lean classification row;</li>
     *   <li>the stateless default-security matrix via
     *       {@link ISecurityTokenService#resolveDefaultGroupFolderTokens(Mutiny.StatelessSession, ISystems, UUID...)}
     *       + {@code createDefaultSecurity(Mutiny.StatelessSession, …)}.</li>
     * </ul>
     */
    @Override
    public Uni<IClassification<?, ?>> create(
            Mutiny.StatelessSession session,
            String name,
            String description,
            ISystems<?, ?> system,
            UUID... identityToken) {
        return create(
                session,
                name,
                description,
                (EnterpriseClassificationDataConcepts) null,
                system,
                (IClassification<?, ?>) null,
                identityToken);
    }

    @Override
    public Uni<IClassification<?, ?>> create(
            Mutiny.StatelessSession session,
            String name,
            String description,
            ISystems<?, ?> system,
            IClassification<?, ?> parent,
            UUID... identityToken) {
        return create(
                session, name, description, (EnterpriseClassificationDataConcepts) null, system, parent, identityToken);
    }

    @Override
    public Uni<IClassification<?, ?>> create(
            Mutiny.StatelessSession session,
            String name,
            String description,
            EnterpriseClassificationDataConcepts concept,
            ISystems<?, ?> system,
            UUID... identityToken) {
        return create(session, name, description, concept, system, (IClassification<?, ?>) null, identityToken);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Uni<IClassification<?, ?>> create(
            Mutiny.StatelessSession session,
            String name,
            String description,
            EnterpriseClassificationDataConcepts concept,
            ISystems<?, ?> system,
            IClassification<?, ?> parent,
            UUID... identityToken) {
        return create(session, name, description, concept, system, (Integer) null, parent, identityToken);
    }

    @Override
    @SuppressWarnings("unchecked")
    public Uni<IClassification<?, ?>> create(
            Mutiny.StatelessSession session,
            String name,
            String description,
            EnterpriseClassificationDataConcepts concept,
            ISystems<?, ?> system,
            Integer sequenceNumber,
            IClassification<?, ?> parent,
            UUID... identityToken) {
        return createStatelessInternal(
                session,
                name,
                description,
                concept == null ? null : concept.classificationValue(),
                system,
                sequenceNumber,
                parent,
                null,
                com.guicedee.activitymaster.fsdm.client.services.administration.ActivityMasterConfiguration.get().isSecurityEnabled(),
                identityToken);
    }

    @Override
    public Uni<IClassification<?, ?>> createInConcept(
            Mutiny.StatelessSession session,
            String name,
            String description,
            String conceptName,
            ISystems<?, ?> system,
            Integer sequenceNumber,
            IClassification<?, ?> parent,
            UUID... identityToken) {
        return createStatelessInternal(
                session, name, description, conceptName, system, sequenceNumber, parent, null, false, identityToken);
    }

    /**
     * Stateless opt-in <strong>scope-restricted</strong> classification create — the stateless twin of
     * {@link #createScopeRestricted(Mutiny.StatelessSession, String, String, EnterpriseClassificationDataConcepts, ISystems, Integer, IClassification, com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken, UUID...)}.
     * Identical to the stateless {@code create} except the row is secured with the <em>restricted</em>
     * matrix (Administrators=CRUD, Systems/Applications/Plugins=create/update/read, <strong>no</strong>
     * Everyone/Everywhere/Guests, plus a <em>read</em> grant for {@code scopeToken}). Because each create
     * runs on its own stateless unit with pre-resolved references, multiple records can be provisioned in
     * parallel across independent stateless sessions.
     */
    @Override
    @SuppressWarnings("unchecked")
    public Uni<IClassification<?, ?>> createScopeRestricted(
            Mutiny.StatelessSession session,
            String name,
            String description,
            EnterpriseClassificationDataConcepts conceptName,
            ISystems<?, ?> system,
            Integer sequenceNumber,
            IClassification<?, ?> parent,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            UUID... identityToken) {
        return createStatelessInternal(
                session,
                name,
                description,
                conceptName == null ? null : conceptName.classificationValue(),
                system,
                sequenceNumber,
                parent,
                scopeToken,
                true,
                identityToken);
    }

    @SuppressWarnings("unchecked")
    private Uni<IClassification<?, ?>> createStatelessInternal(
            Mutiny.StatelessSession session,
            String name,
            String description,
            String concept,
            ISystems<?, ?> system,
            Integer sequenceNumber,
            IClassification<?, ?> parent,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            boolean restricted,
            UUID... identityToken) {
        return createStatelessInternalWithId(
                session,
                name,
                description,
                concept,
                system,
                sequenceNumber,
                parent,
                scopeToken,
                restricted,
                null,
                identityToken);
    }

    @Override
    public Uni<IClassification<?, ?>> createWithId(
            Mutiny.StatelessSession session,
            String name,
            String description,
            EnterpriseClassificationDataConcepts concept,
            ISystems<?, ?> system,
            UUID id,
            UUID... identityToken) {
        return createStatelessInternalWithId(
                session,
                name,
                description,
                concept == null ? null : concept.classificationValue(),
                system,
                null,
                null,
                null,
                false,
                java.util.Objects.requireNonNull(id),
                identityToken);
    }

    @SuppressWarnings("unchecked")
    private Uni<IClassification<?, ?>> createStatelessInternalWithId(
            Mutiny.StatelessSession session,
            String name,
            String description,
            String concept,
            ISystems<?, ?> system,
            Integer sequenceNumber,
            IClassification<?, ?> parent,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            boolean restricted,
            UUID explicitId,
            UUID... identityToken) {
        var enterprise = system.getEnterprise();
        // Resolve the data-concept name to project/prep: the supplied concept, or the default "NoClassification".
        String conceptName = concept != null ? concept : "NoClassification";
        return findInConcept(session, name, conceptName, system, identityToken)
                .onFailure(failureToRecover ->
                        !com.guicedee.activitymaster.fsdm.client.services.SessionUtils.isSerializationFailure(
                                (Throwable) failureToRecover))
                .recoverWithUni(err -> {
                    Classification rootCl = new Classification();
                    if (explicitId != null) rootCl.setId(explicitId);
                    rootCl.setName(name);
                    rootCl.setDescription(description);
                    rootCl.setClassificationSequenceNumber(sequenceNumber == null ? 1 : sequenceNumber);
                    rootCl.setSystemID(system);
                    rootCl.setOriginalSourceSystemID(system.getId());
                    rootCl.setOriginalSourceSystemUniqueID(UUID.fromString("00000000-0000-0000-0000-000000000000"));
                    rootCl.setEnterpriseID(enterprise);

                    IActiveFlagService<?> acService = IGuiceContext.get(IActiveFlagService.class);
                    ISecurityTokenService<?> sts = IGuiceContext.get(ISecurityTokenService.class);

                    return dataConceptService
                            .find(session, conceptName, system, identityToken)
                            .chain(dc -> {
                                if (dc instanceof ClassificationDataConcept cdc) {
                                    rootCl.setConcept(cdc);
                                }
                                return acService.getActiveFlag(session, enterprise, identityToken);
                            })
                            .chain(activeFlag -> {
                                rootCl.setActiveFlagID((ActiveFlag) activeFlag);
                                return rootCl.builder(session)
                                        .persist(rootCl)
                                        .chain(persisted -> sts.resolveDefaultGroupFolderTokens(
                                                        session, system, identityToken)
                                                .chain(tokens -> restricted
                                                        ? rootCl.createScopeRestrictedSecurity(
                                                                session,
                                                                system,
                                                                enterprise,
                                                                activeFlag,
                                                                tokens,
                                                                scopeToken,
                                                                identityToken)
                                                        : rootCl.createDefaultSecurity(
                                                                session, system, enterprise, activeFlag, tokens))
                                                .onFailure(failureToRecover ->
                                                        !com.guicedee.activitymaster.fsdm.client.services.SessionUtils
                                                                .isSerializationFailure((Throwable) failureToRecover))
                                                .recoverWithItem(0L)
                                                .replaceWith((IClassification<?, ?>) rootCl));
                            });
                })
                // Link to the parent hierarchy (idempotent) when a parent is supplied — stateless addChild.
                .chain(cl -> {
                    if (parent == null) {
                        return Uni.createFrom().item(cl);
                    }
                    IClassification<Classification, ClassificationQueryBuilder> pp =
                            (IClassification<Classification, ClassificationQueryBuilder>) parent;
                    return pp.addChild(
                                    session,
                                    (Classification) cl,
                                    NoClassification.toString(),
                                    null,
                                    system,
                                    identityToken)
                            .replaceWith(cl);
                });
    }
}
