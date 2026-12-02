package com.guicedee.activitymaster.fsdm;

import com.entityassist.RootEntity;
import com.entityassist.querybuilder.builders.JoinExpression;
import com.google.common.base.Strings;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.guicedee.activitymaster.fsdm.client.services.IActiveFlagService;
import com.guicedee.activitymaster.fsdm.client.services.IClassificationService;
import com.guicedee.activitymaster.fsdm.client.services.IRelationshipValue;
import com.guicedee.activitymaster.fsdm.client.services.IResourceItemService;
import com.guicedee.activitymaster.fsdm.client.services.ISecurityTokenService;
import com.guicedee.activitymaster.fsdm.client.services.SessionUtils;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.activeflag.IActiveFlag;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.classifications.IClassification;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.resourceitem.IResourceData;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.resourceitem.IResourceItem;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.resourceitem.IResourceItemType;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.systems.ISystems;
import com.guicedee.activitymaster.fsdm.client.services.classifications.DefaultClassifications;
import com.guicedee.activitymaster.fsdm.client.services.exceptions.ResourceItemException;
import com.guicedee.activitymaster.fsdm.db.entities.classifications.Classification;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItem;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItemData;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItemDataValue;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItemType;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItemType_;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItemXClassification;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItemXClassification_;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItemXResourceItemType;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItemXResourceItemType_;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItem_;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.builders.ResourceItemQueryBuilder;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.builders.ResourceItemXClassificationQueryBuilder;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.builders.ResourceItemXResourceItemTypeQueryBuilder;
import com.guicedee.client.IGuiceContext;
import io.smallrye.mutiny.Uni;
import jakarta.persistence.NoResultException;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.ListJoin;
import lombok.extern.log4j.Log4j2;
import org.hibernate.reactive.mutiny.Mutiny;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static com.entityassist.enumerations.Operand.Equals;
import static com.guicedee.activitymaster.fsdm.client.services.administration.ActivityMasterConfiguration.applicationEnterpriseName;
import static com.guicedee.activitymaster.fsdm.client.services.builders.IQueryBuilderSCD.EndOfTime;
import static com.guicedee.activitymaster.fsdm.client.services.builders.IQueryBuilderSCD.convertToUTCDateTime;
import static jakarta.persistence.criteria.JoinType.INNER;

/**
 * A reactive service for managing resource items in the system.
 * <p>
 * This service implements the IResourceItemService interface and provides methods for creating,
 * finding, and managing resource items. All methods return Uni objects to support reactive
 * programming patterns.
 * <p>
 * Key features:
 * - All operations are non-blocking and return Uni objects
 * - Database operations are executed using reactive patterns
 * - Transactions are managed using ReactiveTransactionUtil
 * - Comprehensive logging is provided for debugging and monitoring
 * - In-memory caching is used for frequently accessed data
 * <p>
 * Usage example:
 * <pre>
 * resourceItemService.findByUUID(uuid)
 *     .chain(item -> {
 *         // Process the item
 *         return doSomethingElse(item);
 *     });
 * </pre>
 */
@Log4j2
@Singleton
public class ResourceItemService implements IResourceItemService<ResourceItemService> {

    // Stateless detached-prepped reference-type cache (resource item type), keyed by enterpriseId → name.
    // Safe: detached scalar projection, stable reference types; only cached on a real hit.
    private static final java.util.Map<UUID, java.util.Map<String, IResourceItemType<?, ?>>>
            STATELESS_RESOURCE_ITEM_TYPE_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    private static final UUID ZERO_UUID = UUID.fromString("00000000-0000-0000-0000-000000000000");

    // UUID-based lookup to leverage Hibernate 2nd-level cache
    public io.smallrye.mutiny.Uni<
                    com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.resourceitem.IResourceItemType<
                            ?, ?>>
            getResourceItemTypeById(org.hibernate.reactive.mutiny.Mutiny.StatelessSession session, java.util.UUID id) {
        //noinspection unchecked,rawtypes
        return (io.smallrye.mutiny.Uni)
                session.find(com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItemType.class, id);
    }

    @Inject
    private IClassificationService<?> classificationService;

    @Inject
    private ResourceItemJsonStore jsonStore;

    /**
     * Gets a new ResourceItem instance.
     * This is a lightweight operation that doesn't require a transaction.
     *
     * @return A Uni containing a new ResourceItem instance
     */
    @Override
    public IResourceItem<?, ?> get() {
        log.trace("Getting new ResourceItem instance");
        return new ResourceItem();
    }

    /**
     * Gets a new ResourceItemData instance.
     * This is a lightweight operation that doesn't require a transaction.
     *
     * @return A Uni containing a new ResourceItemData instance
     */
    @Override
    public IResourceData<?, ?, ?> getData() {
        log.trace("Getting new ResourceItemData instance");
        return new ResourceItemData();
    }

    /**
     * Gets a new ResourceItemType instance.
     * This is a lightweight operation that doesn't require a transaction.
     *
     * @return A Uni containing a new ResourceItemType instance
     */
    @Override
    public IResourceItemType<?, ?> getType() {
        log.trace("Getting new ResourceItemType instance");
        return new ResourceItemType();
    }

    /**
     * Stateless end-to-end variant of {@link #createType(Mutiny.StatelessSession, String, String, ISystems, UUID...)}.
     * Existence is checked with a scalar {@code getCount()}; a missing type is inserted (id assigned up
     * front) and secured via the stateless default-security matrix; an existing type is returned as a
     * prepped detached {@code ResourceItemType} (scalar projection — no eager-association hydration).
     */
    @Override
    public Uni<IResourceItemType<?, ?>> createType(
            Mutiny.StatelessSession session,
            String value,
            String description,
            ISystems<?, ?> system,
            UUID... identityToken) {
        return createTypeStateless(session, value, null, description, system, null, false, identityToken);
    }

    @Override
    public Uni<IResourceItemType<?, ?>> createType(
            Mutiny.StatelessSession session,
            String value,
            UUID key,
            String description,
            ISystems<?, ?> system,
            UUID... identityToken) {
        return createTypeStateless(session, value, key, description, system, null, false, identityToken);
    }

    /**
     * Stateless opt-in <strong>scope-restricted</strong> resource-item-type create — the stateless twin of
     * {@link #createTypeScopeRestricted(Mutiny.StatelessSession, String, UUID, String, ISystems, com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken, UUID...)}.
     * The new type is secured with the restricted matrix (no Everyone/Everywhere/Guests; {@code scopeToken}=read).
     * Each create runs on its own stateless unit, so independent stateless sessions can provision types in parallel.
     */
    @Override
    public Uni<IResourceItemType<?, ?>> createTypeScopeRestricted(
            Mutiny.StatelessSession session,
            String value,
            UUID key,
            String description,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            UUID... identityToken) {
        return createTypeStateless(session, value, key, description, system, scopeToken, true, identityToken);
    }

    private Uni<IResourceItemType<?, ?>> createTypeStateless(
            Mutiny.StatelessSession session,
            String value,
            UUID key,
            String description,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            boolean restricted,
            UUID... identityToken) {
        var enterprise = system.getEnterprise();
        return new ResourceItemType()
                .builder(session)
                .withName(value)
                .inActiveRange()
                .inDateRange()
                .withEnterprise(enterprise)
                .getCount()
                .chain(count -> {
                    if (count != null && count > 0) {
                        return new ResourceItemType()
                                .builder(session)
                                .withName(value)
                                .inActiveRange()
                                .inDateRange()
                                .withEnterprise(enterprise)
                                .selectColumn(ResourceItemType_.id)
                                .selectColumn(ResourceItemType_.name)
                                .selectColumn(ResourceItemType_.description)
                                .get(Object[].class)
                                .map(row -> {
                                    ResourceItemType prepped =
                                            new ResourceItemType((UUID) row[0], (String) row[1], (String) row[2]);
                                    prepped.setEnterpriseID(enterprise);
                                    prepped.setFake(false);
                                    return (IResourceItemType<?, ?>) prepped;
                                });
                    }
                    ResourceItemType xr = new ResourceItemType();
                    xr.setId(key == null ? UUID.randomUUID() : key);
                    xr.setName(value);
                    xr.setDescription(description);
                    xr.setOriginalSourceSystemID(system.getId());
                    xr.setSystemID(system);
                    xr.setEnterpriseID(enterprise);
                    IActiveFlagService<?> acService = IGuiceContext.get(IActiveFlagService.class);
                    com.guicedee.activitymaster.fsdm.client.services.ISecurityTokenService<?> sts = IGuiceContext.get(
                            com.guicedee.activitymaster.fsdm.client.services.ISecurityTokenService.class);
                    return acService
                            .getActiveFlag(session, enterprise, identityToken)
                            .chain(activeFlag -> {
                                xr.setActiveFlagID(activeFlag);
                                return xr.builder(session)
                                        .persist(xr)
                                        .chain(persisted -> sts.resolveDefaultGroupFolderTokens(
                                                        session, system, identityToken)
                                                .chain(tokens -> restricted
                                                        ? xr.createScopeRestrictedSecurity(
                                                                session,
                                                                system,
                                                                enterprise,
                                                                activeFlag,
                                                                tokens,
                                                                scopeToken,
                                                                identityToken)
                                                        : xr.createDefaultSecurity(
                                                                session, system, enterprise, activeFlag, tokens))
                                                .onFailure()
                                                .recoverWithItem(0L)
                                                .replaceWith((IResourceItemType<?, ?>) xr));
                            });
                });
    }

    /**
     * When the ResourceItemDataValue is not found for the given id, check whether the ResourceItem exists.
     * <ul>
     *     <li>If the ResourceItem exists but has no ResourceItemData/DataValue → create them.</li>
     *     <li>If the ResourceItem itself is missing → create a default ResourceItem with the "Unknown" type,
     *         together with its ResourceItemData and ResourceItemDataValue.</li>
     * </ul>
     */
    private Uni<Integer> createMissingResourceDataForUpdate(
            Mutiny.StatelessSession session, UUID id, byte[] value, String systemName) {
        String resolvedSystemName = systemName != null
                ? systemName
                : com.guicedee.activitymaster.fsdm.client.services.ISystemsService.ActivityMasterSystemName;

        return SessionUtils.withActivityMaster(applicationEnterpriseName, resolvedSystemName, tuple -> {
            var createSession = tuple.getItem1();
            var createEnterprise = tuple.getItem2();
            var createSystem = tuple.getItem3();
            var createIdentityToken = tuple.getItem4();

            return createSession
                    .get(ResourceItem.class, id)
                    .onItem()
                    .ifNotNull()
                    .transformToUni(existingItem -> createResourceItemDataAndValueInternal(
                                    createSession,
                                    existingItem,
                                    value,
                                    createEnterprise,
                                    createSystem,
                                    createIdentityToken)
                            .replaceWith(1))
                    .onItem()
                    .ifNull()
                    .switchTo(() -> createDefaultResourceItemWithDataInternal(
                                    createSession, id, value, createEnterprise, createSystem, createIdentityToken)
                            .replaceWith(1));
        });
    }

    /**
     * Creates a ResourceItemData and ResourceItemDataValue for an existing ResourceItem that is missing them.
     * Uses the session directly — must be called from within an existing withActivityMaster block.
     */
    private Uni<Void> createResourceItemDataAndValueInternal(
            Mutiny.StatelessSession session,
            ResourceItem resourceItem,
            byte[] data,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise<?, ?> enterprise,
            ISystems<?, ?> system,
            UUID... identityToken) {
        log.debug(
                "Creating missing ResourceItemData and ResourceItemDataValue for ResourceItem: {}",
                resourceItem.getId());

        IActiveFlagService<?> acService = IGuiceContext.get(IActiveFlagService.class);
        return acService.getActiveFlag(session, enterprise, identityToken).chain(activeFlag -> {
            LocalDateTime now = RootEntity.getNow();
            ResourceItemData rid = new ResourceItemData();
            rid.setResource(resourceItem);
            rid.setEffectiveFromDate(convertToUTCDateTime(now));
            rid.setWarehouseCreatedTimestamp(convertToUTCDateTime(now));
            rid.setEffectiveToDate(EndOfTime.atOffset(ZoneOffset.UTC));
            rid.setWarehouseLastUpdatedTimestamp(convertToUTCDateTime(now));
            rid.setActiveFlagID(activeFlag);
            rid.setOriginalSourceSystemID(system.getId());
            rid.setSystemID(system);
            rid.setEnterpriseID(enterprise);

            ResourceItemDataValue dataValue = new ResourceItemDataValue();
            dataValue.setId(resourceItem.getId());
            dataValue.setData(data != null ? data : new byte[0]);
            rid.setDataValue(dataValue);

            return session.insert(rid).chain(() -> session.insert(dataValue)).replaceWithVoid();
        });
    }

    /**
     * Creates a default ResourceItem (with the "Unknown" type), along with its ResourceItemData and ResourceItemDataValue,
     * when no ResourceItem exists for the requested id.
     * Uses the session directly — must be called from within an existing withActivityMaster block.
     */
    private Uni<IResourceItem<?, ?>> createDefaultResourceItemWithDataInternal(
            Mutiny.StatelessSession session,
            UUID id,
            byte[] data,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise<?, ?> enterprise,
            ISystems<?, ?> system,
            UUID... identityToken) {
        log.debug("Creating default ResourceItem with 'Unknown' type for missing id: {}", id);

        IActiveFlagService<?> acService = IGuiceContext.get(IActiveFlagService.class);
        return acService.getActiveFlag(session, enterprise, identityToken).chain(activeFlag -> {
            ResourceItem xr = new ResourceItem();
            xr.setId(id);
            xr.setOriginalSourceSystemID(system.getId());
            xr.setOriginalSourceSystemUniqueID(UUID.fromString("00000000-0000-0000-0000-000000000000"));
            xr.setEffectiveFromDate(convertToUTCDateTime(RootEntity.getNow()));
            xr.setSystemID(system);
            xr.setEnterpriseID(enterprise);
            xr.setActiveFlagID(activeFlag);
            xr.setResourceItemDataType(
                    com.guicedee.activitymaster.fsdm.client.services.classifications.ResourceItemTypes.Unknown
                            .toString());

            return session.insert(xr)
                    .replaceWith(xr)
                    .chain(persisted -> createResourceItemDataAndValueInternal(
                                    session, persisted, data, enterprise, system, identityToken)
                            .replaceWith(persisted))
                    .chain(persisted -> addResourceItemTypeRelationshipInternal(
                                    session,
                                    persisted,
                                    com.guicedee.activitymaster.fsdm.client.services.classifications.ResourceItemTypes
                                            .Unknown.toString(),
                                    com.guicedee.activitymaster.fsdm.client.services.classifications.ResourceItemTypes
                                            .Unknown.toString(),
                                    system,
                                    enterprise,
                                    identityToken)
                            .replaceWith(persisted))
                    .map(persisted -> (IResourceItem<?, ?>) persisted);
        });
    }

    /**
     * Internal method that uses the session directly — called from within an existing withActivityMaster block.
     */
    private Uni<Void> addResourceItemTypeRelationshipInternal(
            Mutiny.StatelessSession session,
            IResourceItem<?, ?> resourceItem,
            String typeName,
            String value,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise<?, ?> enterprise,
            UUID... identityToken) {
        return addResourceItemTypeRelationshipInternal(
                session, resourceItem, typeName, value, system, enterprise, null, identityToken);
    }

    /**
     * Internal method that uses the session directly — called from within an existing withActivityMaster block.
     * When {@code scopeToken} is non-null the relationship is secured with the restricted matrix instead of the
     * public/default matrix.
     */
    private Uni<Void> addResourceItemTypeRelationshipInternal(
            Mutiny.StatelessSession session,
            IResourceItem<?, ?> resourceItem,
            String typeName,
            String value,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise<?, ?> enterprise,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            UUID... identityToken) {
        return findResourceItemType(session, typeName, system, identityToken).chain(resourceItemType -> {
            return classificationService
                    .find(session, DefaultClassifications.NoClassification.toString(), system, identityToken)
                    .chain(classification -> {
                        ResourceItemXResourceItemType relationship = new ResourceItemXResourceItemType();
                        relationship.setResourceItemID((ResourceItem) resourceItem);
                        relationship.setResourceItemTypeID((ResourceItemType) resourceItemType);
                        relationship.setClassificationID(classification);
                        relationship.setValue("");
                        relationship.setSystemID(system);
                        relationship.setEnterpriseID(enterprise);

                        IActiveFlagService<?> afs = IGuiceContext.get(IActiveFlagService.class);
                        return afs.getActiveFlag(session, enterprise, identityToken)
                                .chain(activeFlag -> {
                                    relationship.setActiveFlagID((IActiveFlag<?, ?>) activeFlag);
                                    relationship.setOriginalSourceSystemID(system.getId());
                                    LocalDateTime now = RootEntity.getNow();
                                    relationship.setEffectiveFromDate(convertToUTCDateTime(now));
                                    relationship.setEffectiveToDate(EndOfTime.atOffset(ZoneOffset.UTC));
                                    relationship.setWarehouseCreatedTimestamp(convertToUTCDateTime(now));
                                    relationship.setWarehouseLastUpdatedTimestamp(convertToUTCDateTime(now));

                                    return session.insert(relationship)
                                            .replaceWith(Uni.createFrom().item(relationship));
                                })
                                .chain(persisted -> {
                                    // Apply the chosen security matrix to the relationship row
                                    return (scopeToken == null
                                                    ? relationship.createDefaultSecurity(session, system, identityToken)
                                                    : relationship.createScopeRestrictedSecurity(
                                                            session, system, scopeToken, identityToken))
                                            .replaceWithVoid();
                                });
                    });
        });
    }

    // ============================================================================================
    // Stateless read twins of findByClassification / findByClassificationAll. The link/type joins and
    // the lazy resource-item fetch are stateless-safe (Mutiny.StatelessSession supports fetch).
    // ============================================================================================

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Uni<IResourceItem<?, ?>> findByClassification(
            Mutiny.StatelessSession session,
            String resourceType,
            String classification,
            String value,
            ISystems<?, ?> systems,
            UUID... identityToken) {
        log.trace(
                "Finding resource by classification (stateless) - resourceType: {}, classification: {}, value: {}",
                resourceType,
                classification,
                value);
        return classificationService
                .find(session, classification, systems, identityToken)
                .chain(clazz -> {
                    if (clazz == null) {
                        return Uni.createFrom().nullItem();
                    }
                    try {
                        ResourceItemXClassification res = new ResourceItemXClassification();
                        ResourceItemXClassificationQueryBuilder builder = res.builder(session);

                        builder.where(ResourceItemXClassification_.classificationID, Equals, (Classification) clazz);
                        if (!Strings.isNullOrEmpty(value)) {
                            builder.where(ResourceItemXClassification_.value, Equals, value);
                        }

                        JoinExpression<ResourceItem, ResourceItem, ResourceItemXClassification> resourceJoin =
                                new JoinExpression<>();
                        ResourceItemQueryBuilder itemQueryBuilder = new ResourceItem().builder(session);
                        builder.join(
                                ResourceItemXClassification_.resourceItemID,
                                itemQueryBuilder,
                                JoinType.INNER,
                                resourceJoin);

                        ListJoin<ResourceItem, ResourceItemXResourceItemType> resourceItemTypesJoin =
                                resourceJoin.getGeneratedRoot().join(ResourceItem_.types, INNER);

                        Join<ResourceItemXResourceItemType, ResourceItemType> resourceTypesJoin =
                                resourceItemTypesJoin.join(ResourceItemXResourceItemType_.resourceItemTypeID, INNER);

                        resourceTypesJoin.on(builder.getCriteriaBuilder()
                                .equal(resourceTypesJoin.get(ResourceItemType_.name), resourceType));

                        return builder.get()
                                .chain(exists -> exists != null
                                        ? session.fetch(exists.getResourceItemID())
                                        : Uni.createFrom()
                                                .failure(new ResourceItemException(
                                                        "Cannot find resource item for classification: %s"
                                                                .formatted(classification))));
                    } catch (Exception e) {
                        log.error(
                                "Error finding resource by classification (stateless) - resourceType: {}, classification: {}, value: {}",
                                resourceType,
                                classification,
                                value,
                                e);
                        return Uni.createFrom().failure(e);
                    }
                });
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Uni<List<IRelationshipValue<IResourceItem<?, ?>, IClassification<?, ?>, ?>>> findByClassificationAll(
            Mutiny.StatelessSession session,
            String resourceType,
            String classification,
            String value,
            ISystems<?, ?> systems,
            UUID... identityToken) {
        log.trace(
                "Finding all resources by classification (stateless) - resourceType: {}, classification: {}, value: {}",
                resourceType,
                classification,
                value);
        return classificationService
                .find(session, classification, systems, identityToken)
                .chain(clazz -> {
                    if (clazz == null) {
                        return Uni.createFrom()
                                .item(
                                        Collections
                                                .<IRelationshipValue<IResourceItem<?, ?>, IClassification<?, ?>, ?>>
                                                        emptyList());
                    }
                    ResourceItemXClassification res = new ResourceItemXClassification();
                    ResourceItemXClassificationQueryBuilder builder = res.builder(session);

                    builder.where(ResourceItemXClassification_.classificationID, Equals, (Classification) clazz);
                    if (!Strings.isNullOrEmpty(value)) {
                        builder.where(ResourceItemXClassification_.value, Equals, value);
                    }

                    JoinExpression<ResourceItem, ResourceItem, ResourceItemXClassification> resourceJoin =
                            new JoinExpression<>();
                    ResourceItemQueryBuilder itemQueryBuilder = new ResourceItem().builder(session);
                    builder.join(
                            ResourceItemXClassification_.resourceItemID,
                            itemQueryBuilder,
                            JoinType.INNER,
                            resourceJoin);

                    ListJoin<ResourceItem, ResourceItemXResourceItemType> resourceItemTypesJoin =
                            resourceJoin.getGeneratedRoot().join(ResourceItem_.types, INNER);

                    Join<ResourceItemXResourceItemType, ResourceItemType> resourceTypesJoin =
                            resourceItemTypesJoin.join(ResourceItemXResourceItemType_.resourceItemTypeID, INNER);

                    resourceTypesJoin.on(builder.getCriteriaBuilder()
                            .equal(resourceTypesJoin.get(ResourceItemType_.name), resourceType));

                    return builder.getAll()
                            .map(results -> {
                                List<IRelationshipValue<IResourceItem<?, ?>, IClassification<?, ?>, ?>> castedResults =
                                        (List<IRelationshipValue<IResourceItem<?, ?>, IClassification<?, ?>, ?>>)
                                                (List<?>) results;
                                return castedResults;
                            })
                            .onFailure()
                            .invoke(e -> log.error(
                                    "Error finding all resources by classification (stateless) - resourceType: {}, classification: {}, value: {}",
                                    resourceType,
                                    classification,
                                    value,
                                    e));
                });
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Uni<IResourceItem<?, ?>> findByUUID(Mutiny.StatelessSession session, UUID uuid) {
        ResourceItem res = new ResourceItem();
        return (Uni) res.builder(session)
                .where(ResourceItem_.id, Equals, uuid)
                .inActiveRange()
                .inDateRange()
                .get();
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Uni<IResourceItem<?, ?>> create(
            Mutiny.StatelessSession session,
            String identityResourceType,
            String resourceItemDataValue,
            ISystems<?, ?> system,
            UUID... identityToken) {
        return createStateless(
                session,
                identityResourceType,
                null,
                resourceItemDataValue,
                ZERO_UUID,
                RootEntity.getNow(),
                null,
                system,
                null,
                false,
                identityToken);
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Uni<IResourceItem<?, ?>> create(
            Mutiny.StatelessSession session,
            String identityResourceType,
            String resourceItemDataValue,
            byte[] data,
            ISystems<?, ?> system,
            UUID... identityToken) {
        return createStateless(
                session,
                identityResourceType,
                null,
                resourceItemDataValue,
                ZERO_UUID,
                RootEntity.getNow(),
                data,
                system,
                null,
                false,
                identityToken);
    }

    @Override
    public Uni<IResourceItem<?, ?>> create(
            Mutiny.StatelessSession session,
            String identityResourceType,
            UUID key,
            String resourceItemDataValue,
            ISystems<?, ?> system,
            UUID... identityToken) {
        return createStateless(
                session,
                identityResourceType,
                key,
                resourceItemDataValue,
                ZERO_UUID,
                RootEntity.getNow(),
                null,
                system,
                null,
                false,
                identityToken);
    }

    @Override
    public Uni<IResourceItem<?, ?>> create(
            Mutiny.StatelessSession session,
            String identityResourceType,
            UUID key,
            String resourceItemDataValue,
            byte[] data,
            ISystems<?, ?> system,
            UUID... identityToken) {
        return createStateless(
                session,
                identityResourceType,
                key,
                resourceItemDataValue,
                ZERO_UUID,
                RootEntity.getNow(),
                data,
                system,
                null,
                false,
                identityToken);
    }

    @Override
    public Uni<IResourceItem<?, ?>> create(
            Mutiny.StatelessSession session,
            String identityResourceType,
            String resourceItemDataValue,
            UUID originalSourceSystemUniqueID,
            LocalDateTime effectiveFromDate,
            ISystems<?, ?> system,
            UUID... identityToken) {
        return createStateless(
                session,
                identityResourceType,
                null,
                resourceItemDataValue,
                originalSourceSystemUniqueID,
                effectiveFromDate,
                null,
                system,
                null,
                false,
                identityToken);
    }

    @Override
    public Uni<IResourceItem<?, ?>> create(
            Mutiny.StatelessSession session,
            String identityResourceType,
            String resourceItemDataValue,
            UUID originalSourceSystemUniqueID,
            LocalDateTime effectiveFromDate,
            byte[] data,
            ISystems<?, ?> system,
            UUID... identityToken) {
        return createStateless(
                session,
                identityResourceType,
                null,
                resourceItemDataValue,
                originalSourceSystemUniqueID,
                effectiveFromDate,
                data,
                system,
                null,
                false,
                identityToken);
    }

    @Override
    public Uni<IResourceItem<?, ?>> create(
            Mutiny.StatelessSession session,
            String identityResourceType,
            UUID key,
            String resourceItemDataValue,
            UUID originalSourceSystemUniqueID,
            LocalDateTime effectiveFromDate,
            ISystems<?, ?> system,
            UUID... identityToken) {
        return createStateless(
                session,
                identityResourceType,
                key,
                resourceItemDataValue,
                originalSourceSystemUniqueID,
                effectiveFromDate,
                null,
                system,
                null,
                false,
                identityToken);
    }

    @Override
    public Uni<IResourceItem<?, ?>> create(
            Mutiny.StatelessSession session,
            String identityResourceType,
            UUID key,
            String resourceItemDataValue,
            UUID originalSourceSystemUniqueID,
            LocalDateTime effectiveFromDate,
            byte[] data,
            ISystems<?, ?> system,
            UUID... identityToken) {
        return createStateless(
                session,
                identityResourceType,
                key,
                resourceItemDataValue,
                originalSourceSystemUniqueID,
                effectiveFromDate,
                data,
                system,
                null,
                false,
                identityToken);
    }

    /**
     * Stateless opt-in <strong>scope-restricted</strong> resource-item create — the stateless twin of
     * {@link #createScopeRestricted(Mutiny.StatelessSession, String, UUID, String, UUID, LocalDateTime, byte[], ISystems, com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken, UUID...)}.
     * Secures both the resource-item data row <em>and</em> its type relationship with the restricted matrix
     * (no Everyone/Everywhere/Guests; {@code scopeToken}=read). Each create runs on its own stateless unit,
     * so independent stateless sessions can provision items in parallel.
     */
    @Override
    public Uni<IResourceItem<?, ?>> createScopeRestricted(
            Mutiny.StatelessSession session,
            String identityResourceType,
            UUID key,
            String resourceItemDataValue,
            UUID originalSourceSystemUniqueID,
            LocalDateTime effectiveFromDate,
            byte[] data,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            UUID... identityToken) {
        return createStateless(
                session,
                identityResourceType,
                key,
                resourceItemDataValue,
                originalSourceSystemUniqueID,
                effectiveFromDate,
                data,
                system,
                scopeToken,
                true,
                identityToken);
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Uni<IResourceItem<?, ?>> createScopeRestricted(
            Mutiny.StatelessSession session,
            String identityResourceType,
            String resourceItemDataValue,
            byte[] data,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            UUID... identityToken) {
        return createStateless(
                session,
                identityResourceType,
                null,
                resourceItemDataValue,
                ZERO_UUID,
                RootEntity.getNow(),
                data,
                system,
                scopeToken,
                true,
                identityToken);
    }

    /**
     * Single stateless create implementation mirroring the managed {@code createInternal}: honours
     * {@code key} (idempotent find-or-insert by id), {@code originalSourceSystemUniqueID} and
     * {@code effectiveFromDate}; inserts the {@code ResourceItem} + {@code ResourceItemData}(+{@code Value});
     * provisions default or scope-restricted security; <strong>and links the resource-item-TYPE
     * relationship</strong> (the step the earlier stateless create omitted, so {@code identityResourceType}
     * was previously ignored). JSON payloads use the configured MongoDB collection when routing is enabled.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private Uni<IResourceItem<?, ?>> createStateless(
            Mutiny.StatelessSession session,
            String identityResourceType,
            UUID key,
            String resourceItemDataValue,
            UUID originalSourceSystemUniqueID,
            LocalDateTime effectiveFromDate,
            byte[] data,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            boolean restricted,
            UUID... identityToken) {
        var enterprise = system.getEnterprise();
        IActiveFlagService<?> acService = IGuiceContext.get(IActiveFlagService.class);
        com.guicedee.activitymaster.fsdm.client.services.ISecurityTokenService<?> sts =
                IGuiceContext.get(com.guicedee.activitymaster.fsdm.client.services.ISecurityTokenService.class);
        // Idempotency by key (mirrors the managed findByUUID recover). A null key is always a fresh insert.
        Uni<IResourceItem<?, ?>> lookup = (key == null)
                ? Uni.createFrom().failure(new NoResultException("no key — create new resource item"))
                : findByUUID(session, key);
        return lookup.onFailure(NoResultException.class)
                .recoverWithUni(e -> acService
                        .getActiveFlag(session, enterprise, identityToken)
                        .chain(activeFlag -> {
                            ResourceItem xr = new ResourceItem();
                            xr.setId(key == null ? UUID.randomUUID() : key);
                            xr.setOriginalSourceSystemID(system.getId());
                            xr.setOriginalSourceSystemUniqueID(originalSourceSystemUniqueID);
                            xr.setEffectiveFromDate(convertToUTCDateTime(effectiveFromDate));
                            xr.setSystemID(system);
                            xr.setEnterpriseID(enterprise);
                            xr.setActiveFlagID(activeFlag);
                            xr.setResourceItemDataType(resourceItemDataValue);
                            return xr.builder(session)
                                    .persist(xr)
                                    .replaceWith(xr)
                                    .chain(persisted -> {
                                        ResourceItemData rid = new ResourceItemData();
                                        rid.setResource(persisted);
                                        LocalDateTime now = RootEntity.getNow();
                                        rid.setEffectiveFromDate(convertToUTCDateTime(now));
                                        rid.setWarehouseCreatedTimestamp(convertToUTCDateTime(now));
                                        rid.setEffectiveToDate(EndOfTime.atOffset(ZoneOffset.UTC));
                                        rid.setWarehouseLastUpdatedTimestamp(convertToUTCDateTime(now));
                                        rid.setActiveFlagID(activeFlag);
                                        rid.setOriginalSourceSystemID(system.getId());
                                        rid.setSystemID(system);
                                        rid.setEnterpriseID(enterprise);
                                        boolean jsonRoute = jsonStore.shouldStoreJson(identityResourceType, data);
                                        ResourceItemDataValue dataValue = new ResourceItemDataValue();
                                        dataValue.setId(persisted.getId());
                                        dataValue.setData(jsonRoute || data == null ? new byte[0] : data);
                                        rid.setDataValue(dataValue);
                                        return session.insert(rid)
                                                .chain(() -> session.insert(rid.getDataValue()))
                                                .chain(() -> sts.resolveDefaultGroupFolderTokens(
                                                                session, system, identityToken)
                                                        .chain(tokens -> restricted
                                                                ? persisted.createScopeRestrictedSecurity(
                                                                        session,
                                                                        system,
                                                                        enterprise,
                                                                        activeFlag,
                                                                        tokens,
                                                                        scopeToken,
                                                                        identityToken)
                                                                : persisted.createDefaultSecurity(
                                                                        session,
                                                                        system,
                                                                        enterprise,
                                                                        activeFlag,
                                                                        tokens))
                                                        .onFailure()
                                                        .recoverWithItem(0L))
                                                // Link the resource-item-TYPE relationship (the step the prior
                                                // stateless create omitted).
                                                .chain(() -> addResourceItemTypeRelationshipStateless(
                                                        session,
                                                        persisted,
                                                        identityResourceType,
                                                        resourceItemDataValue,
                                                        system,
                                                        scopeToken,
                                                        identityToken))
                                                .call(() -> jsonRoute
                                                        ? jsonStore.store(identityResourceType, persisted.getId(), data)
                                                        : Uni.createFrom().voidItem())
                                                .replaceWith((IResourceItem<?, ?>) persisted);
                                    });
                        }));
    }

    @Override
    public Uni<Void> updateResourceData(
            Mutiny.StatelessSession session, byte[] data, UUID resourceItemId, String systemName) {
        return updateResourceData(session, data, resourceItemId);
    }

    @Override
    public Uni<Void> storeResourceDataValue(Mutiny.StatelessSession session, UUID valueId, byte[] data) {
        requireBinaryTransaction(session);
        ResourceItemDataValue value = new ResourceItemDataValue();
        value.setId(java.util.Objects.requireNonNull(valueId, "Binary value ID required"));
        value.setData(
                java.util.Objects.requireNonNull(data, "Binary data required").clone());
        return session.insert(value);
    }

    @Override
    public Uni<byte[]> getResourceDataValue(Mutiny.StatelessSession session, UUID valueId) {
        java.util.Objects.requireNonNull(valueId, "Binary value ID required");
        return session.createNativeQuery(
                        "select resourceitemdatavalue from resource.resourceitemdatavalue where resourceitemdatavalueid=:id",
                        byte[].class)
                .setParameter("id", valueId)
                .getSingleResultOrNull()
                .map(value -> value == null ? null : value.clone());
    }

    private static void requireBinaryTransaction(Mutiny.StatelessSession session) {
        if (session == null || session.currentTransaction() == null)
            throw new IllegalStateException("Binary resource writes require a caller-owned stateless transaction");
    }

    @Override
    public Uni<IResourceItem<?, ?>> createBinaryScopeRestricted(
            Mutiny.StatelessSession session,
            String type,
            UUID resourceId,
            String dataType,
            byte[] data,
            OffsetDateTime effectiveFrom,
            String typeClassification,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            UUID... identityToken) {
        requireBinaryTransaction(session);
        java.util.Objects.requireNonNull(scopeToken, "Private resource scope token required");
        java.util.Objects.requireNonNull(effectiveFrom, "Effective date required");
        byte[] binary =
                java.util.Objects.requireNonNull(data, "Binary data required").clone();
        var enterprise = system.getEnterprise();
        IActiveFlagService<?> afs = IGuiceContext.get(IActiveFlagService.class);
        ISecurityTokenService<?> sts = IGuiceContext.get(ISecurityTokenService.class);
        return afs.getActiveFlag(session, enterprise, identityToken).chain(activeFlag -> {
            ResourceItem item = new ResourceItem();
            item.setId(java.util.Objects.requireNonNull(resourceId, "Resource ID required"));
            item.setResourceItemDataType(java.util.Objects.requireNonNull(dataType, "Resource data type required"));
            item.setSystemID(system);
            item.setEnterpriseID(enterprise);
            item.setActiveFlagID(activeFlag);
            item.setOriginalSourceSystemID(system.getId());
            item.setOriginalSourceSystemUniqueID(ZERO_UUID);
            item.setEffectiveFromDate(effectiveFrom);
            item.setEffectiveToDate(EndOfTime.atOffset(ZoneOffset.UTC));
            item.setWarehouseCreatedTimestamp(effectiveFrom);
            item.setWarehouseLastUpdatedTimestamp(effectiveFrom);
            return session.insert(item)
                    .chain(() -> storeResourceDataValue(session, resourceId, binary))
                    .chain(() -> sts.resolveDefaultGroupFolderTokens(session, system, identityToken)
                            .chain(tokens -> item.createScopeRestrictedSecurity(
                                    session, system, enterprise, activeFlag, tokens, scopeToken, identityToken)))
                    .chain(() -> addResourceItemTypeRelationshipStateless(
                            session, item, type, dataType, system, scopeToken, typeClassification, true, identityToken))
                    .replaceWith((IResourceItem<?, ?>) item);
        });
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Uni<Void> updateResourceData(Mutiny.StatelessSession session, byte[] data, UUID resourceItemId) {
        return session.withTransaction(tx -> session.createSelectionQuery(
                        "select dv.id, rd.resource.id from ResourceItemData rd join rd.dataValue dv "
                                + "where rd.id = :id or rd.resource.id = :id", Object[].class)
                .setParameter("id", resourceItemId)
                .getSingleResultOrNull()
                .onItem().ifNotNull().transformToUni(row -> {
                    UUID valueId = (UUID) row[0];
                    UUID itemId = (UUID) row[1];
                    return jsonStore.findJsonCollection(session, itemId).chain(collection ->
                            session.createNativeQuery(
                                            "update resource.resourceitemdatavalue set resourceitemdatavalue = :val "
                                                    + "where resourceitemdatavalueid = :id")
                                    .setParameter("id", valueId)
                                    .setParameter("val", collection != null ? new byte[0] : data)
                                    .executeUpdate()
                                    .call(() -> collection != null
                                            ? jsonStore.storeInCollection(collection, itemId, data)
                                            : Uni.createFrom().voidItem()));
                }).replaceWithVoid());
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Uni<IResourceItemType<?, ?>> findResourceItemType(
            Mutiny.StatelessSession session, String type, ISystems<?, ?> system, UUID... identityToken) {
        var enterprise = system.getEnterprise();
        UUID enterpriseId = enterprise.getId();
        java.util.Map<String, IResourceItemType<?, ?>> byName = STATELESS_RESOURCE_ITEM_TYPE_CACHE.computeIfAbsent(
                enterpriseId, k -> new java.util.concurrent.ConcurrentHashMap<>());
        IResourceItemType<?, ?> hit = byName.get(type);
        if (hit != null) {
            return Uni.createFrom().item((IResourceItemType<?, ?>) hit);
        }
        Uni<IResourceItemType<?, ?>> resolved = new ResourceItemType()
                .builder(session)
                .withName(type)
                .withEnterprise(enterprise)
                .inActiveRange()
                .inDateRange()
                .selectColumn(com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItemType_.id)
                .selectColumn(com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItemType_.name)
                .selectColumn(com.guicedee.activitymaster.fsdm.db.entities.resourceitem.ResourceItemType_.description)
                .get(Object[].class)
                .map(row -> {
                    ResourceItemType prepped = new ResourceItemType((UUID) row[0], (String) row[1], (String) row[2]);
                    prepped.setEnterpriseID(enterprise);
                    prepped.setFake(false);
                    return (IResourceItemType<?, ?>) prepped;
                });
        return resolved.onItem().invoke(t -> {
            if (t != null && t.getId() != null) byName.put(type, t);
        });
    }

    // ============================================================================================
    // Stateless finder / relationship twins.
    // ============================================================================================

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Uni<IResourceItem<?, ?>> findByOriginalSourceUniqueID(
            Mutiny.StatelessSession session,
            UUID originalSourceUniqueID,
            ISystems<?, ?> systems,
            UUID... identityToken) {
        log.trace("Finding resource by original source unique ID (stateless): {}", originalSourceUniqueID);
        return (Uni) new ResourceItem()
                .builder(session)
                .where(ResourceItem_.originalSourceSystemUniqueID, Equals, originalSourceUniqueID)
                .inActiveRange()
                .inDateRange()
                .get();
    }

    @Override
    public Uni<List<IResourceItem<?, ?>>> findByResourceItemType(
            Mutiny.StatelessSession session, String type, ISystems<?, ?> systems, UUID... identityToken) {
        return findByResourceItemType(session, type, null, systems, identityToken);
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Uni<List<IResourceItem<?, ?>>> findByResourceItemType(
            Mutiny.StatelessSession session, String type, String value, ISystems<?, ?> systems, UUID... identityToken) {
        log.trace("Finding resources by type (stateless): {} and value: {}", type, value);
        var enterprise = systems.getEnterprise();
        return findResourceItemType(session, type, systems, identityToken)
                .onFailure(jakarta.persistence.NoResultException.class)
                .recoverWithItem(
                        (com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.resourceitem
                                                .IResourceItemType<
                                        ?, ?>)
                                null)
                .chain(resourceItemType -> {
                    if (resourceItemType == null) {
                        return Uni.createFrom().item(Collections.<IResourceItem<?, ?>>emptyList());
                    }
                    ResourceItemQueryBuilder aqb = new ResourceItem().builder(session);
                    aqb.withEnterprise(enterprise).inActiveRange().inDateRange();
                    com.entityassist.querybuilder.builders.JoinExpression<?, ?, ?> joinExpression =
                            new com.entityassist.querybuilder.builders.JoinExpression<>();
                    ResourceItemXResourceItemTypeQueryBuilder qb = new ResourceItemXResourceItemType().builder(session);
                    qb.withEnterprise(enterprise).inActiveRange().inDateRange();
                    if (value != null) {
                        qb.withValue(value);
                    }
                    qb.where(ResourceItemXResourceItemType_.resourceItemTypeID, Equals, (ResourceItemType)
                            resourceItemType);
                    aqb.join(ResourceItem_.types, qb, jakarta.persistence.criteria.JoinType.INNER, joinExpression);
                    return (Uni<List<IResourceItem<?, ?>>>) (Uni<?>) aqb.getAll();
                });
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Uni<Void> addResourceItemTypeRelationship(
            Mutiny.StatelessSession session,
            IResourceItem<?, ?> resourceItem,
            String typeName,
            String value,
            ISystems<?, ?> system,
            UUID... identityToken) {
        return addResourceItemTypeRelationshipStateless(
                session, resourceItem, typeName, value, system, null, identityToken);
    }

    /**
     * Stateless resource-item-type relationship insert. When {@code scopeToken} is {@code null} the link gets
     * the default-security matrix; otherwise it gets the scope-restricted matrix (so a scope-restricted
     * resource-item create secures both its data row and its type link consistently).
     */
    private Uni<Void> addResourceItemTypeRelationshipStateless(
            Mutiny.StatelessSession session,
            IResourceItem<?, ?> resourceItem,
            String typeName,
            String value,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            UUID... identityToken) {
        return addResourceItemTypeRelationshipStateless(
                session,
                resourceItem,
                typeName,
                value,
                system,
                scopeToken,
                DefaultClassifications.NoClassification.toString(),
                false,
                identityToken);
    }

    private Uni<Void> addResourceItemTypeRelationshipStateless(
            Mutiny.StatelessSession session,
            IResourceItem<?, ?> resourceItem,
            String typeName,
            String value,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            String classificationName,
            boolean strictSecurity,
            UUID... identityToken) {
        log.trace(
                "Adding resource item type relationship (stateless): {} for item: {}", typeName, resourceItem.getId());
        final var enterprise = system.getEnterprise();
        com.guicedee.activitymaster.fsdm.client.services.ISecurityTokenService<?> sts =
                IGuiceContext.get(com.guicedee.activitymaster.fsdm.client.services.ISecurityTokenService.class);
        return findResourceItemType(session, typeName, system, identityToken)
                .chain(resourceItemType -> classificationService
                        .find(session, classificationName, system, identityToken)
                        .chain(classification -> {
                            ResourceItemXResourceItemType relationship = new ResourceItemXResourceItemType();
                            relationship.setResourceItemID((ResourceItem) resourceItem);
                            relationship.setResourceItemTypeID((ResourceItemType) resourceItemType);
                            relationship.setClassificationID(classification);
                            relationship.setValue("");
                            relationship.setSystemID(system);
                            relationship.setEnterpriseID(enterprise);
                            relationship.setOriginalSourceSystemID(system.getId());
                            IActiveFlagService<?> afs = IGuiceContext.get(IActiveFlagService.class);
                            return afs.getActiveFlag(session, enterprise, identityToken)
                                    .chain(activeFlag -> {
                                        relationship.setActiveFlagID((IActiveFlag<?, ?>) activeFlag);
                                        LocalDateTime now = RootEntity.getNow();
                                        relationship.setEffectiveFromDate(convertToUTCDateTime(now));
                                        relationship.setEffectiveToDate(EndOfTime.atOffset(ZoneOffset.UTC));
                                        relationship.setWarehouseCreatedTimestamp(convertToUTCDateTime(now));
                                        relationship.setWarehouseLastUpdatedTimestamp(convertToUTCDateTime(now));
                                        if (relationship.getId() == null) {
                                            relationship.setId(UUID.randomUUID());
                                        }
                                        com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.base
                                                        .IWarehouseCoreTable
                                                core = (com.guicedee.activitymaster.fsdm.client.services.builders
                                                                .warehouse.base.IWarehouseCoreTable)
                                                        relationship;
                                        return session.insert(relationship).chain(() -> {
                                            Uni<Long> grants = sts.resolveDefaultGroupFolderTokens(
                                                            session, system, identityToken)
                                                    .chain(tokens -> scopeToken == null
                                                            ? core.createDefaultSecurity(
                                                                    session,
                                                                    system,
                                                                    enterprise,
                                                                    activeFlag,
                                                                    tokens,
                                                                    identityToken)
                                                            : core.createScopeRestrictedSecurity(
                                                                    session,
                                                                    system,
                                                                    enterprise,
                                                                    activeFlag,
                                                                    tokens,
                                                                    scopeToken,
                                                                    identityToken));
                                            return (strictSecurity
                                                            ? grants
                                                            : grants.onFailure().recoverWithItem(0L))
                                                    .replaceWithVoid();
                                        });
                                    });
                        }));
    }

    @Override
    public Uni<List<io.vertx.core.json.JsonObject>> findJsonResourceData(io.vertx.core.json.JsonObject query) {
        log.trace("Finding JSON resource item data with criteria: {}", query);
        return jsonStore.find(query);
    }

    @Override
    public Uni<io.vertx.core.json.JsonObject> getJsonResourceData(UUID resourceItemId) {
        log.trace("Getting JSON resource item data for: {}", resourceItemId);
        return jsonStore.fetch(resourceItemId).map(bytes -> {
            if (bytes == null || bytes.length == 0) {
                return null;
            }
            String json = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            try {
                return new io.vertx.core.json.JsonObject(json);
            } catch (Exception notAnObject) {
                return new io.vertx.core.json.JsonObject().put("payload", json);
            }
        });
    }

    @Override
    public Uni<List<io.vertx.core.json.JsonObject>> findJsonResourceData(
            String collection, io.vertx.core.json.JsonObject query) {
        log.trace("Finding JSON resource item data in collection '{}' with criteria: {}", collection, query);
        return jsonStore.find(collection, query);
    }

    @Override
    public Uni<Void> updateJsonResourceField(UUID resourceItemId, String fieldPath, Object value) {
        log.trace("Setting JSON field '{}' on resource item: {}", fieldPath, resourceItemId);
        return jsonStore.setField(resourceItemId, fieldPath, value);
    }

    @Override
    public Uni<Void> removeJsonResourceField(UUID resourceItemId, String fieldPath) {
        log.trace("Removing JSON field '{}' on resource item: {}", fieldPath, resourceItemId);
        return jsonStore.unsetField(resourceItemId, fieldPath);
    }

    @Override
    public Uni<Void> addJsonResourceChild(UUID resourceItemId, String arrayPath, io.vertx.core.json.JsonObject child) {
        log.trace("Appending JSON child to '{}' on resource item: {}", arrayPath, resourceItemId);
        return jsonStore.pushChild(resourceItemId, arrayPath, child);
    }

    @Override
    public Uni<Void> removeJsonResourceChild(UUID resourceItemId, String arrayPath, Object match) {
        log.trace("Removing JSON children from '{}' on resource item: {}", arrayPath, resourceItemId);
        return jsonStore.pullChild(resourceItemId, arrayPath, match);
    }
}
