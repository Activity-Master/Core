package com.guicedee.activitymaster.fsdm.db.abstraction;

import com.guicedee.activitymaster.fsdm.SecurityTokenService;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.base.IWarehouseCoreTable;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.systems.ISystems;
import com.guicedee.activitymaster.fsdm.db.abstraction.builders.QueryBuilderCore;
import com.guicedee.activitymaster.fsdm.db.abstraction.builders.QueryBuilderSecurities;
import com.guicedee.activitymaster.fsdm.db.entities.enterprise.Enterprise;
import com.guicedee.activitymaster.fsdm.db.entities.security.SecurityToken;
import com.guicedee.activitymaster.fsdm.db.entities.systems.Systems;
import com.google.inject.Inject;
import io.smallrye.mutiny.Uni;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Transient;
import lombok.extern.log4j.Log4j2;
import org.hibernate.reactive.mutiny.Mutiny;

import java.io.Serial;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.guicedee.client.IGuiceContext.*;

/**
 * @param <J>
 * @author Marc Magon
 * @version 1.0
 * @since 06 Dec 2016
 */
@SuppressWarnings("unchecked")
@MappedSuperclass()
@Log4j2
public abstract class WarehouseCoreTable<
                J extends WarehouseCoreTable<J, Q, I, S>,
                Q extends QueryBuilderCore<Q, J, I>,
                I extends java.util.UUID,
                S extends WarehouseSecurityTable<S, ?, ?>>
        extends WarehouseBaseTable<J, Q, I> implements IWarehouseCoreTable<J, Q, I, S> {
    @Serial
    private static final long serialVersionUID = 1L;

    @Inject
    @Transient
    private transient SecurityTokenService securityTokenService;

    public WarehouseCoreTable() {}

    /**
     * Resolves the {@link SecurityTokenService} for per-row default-security creation. The {@code @Inject}
     * field is only populated on Guice-constructed instances; entities materialised by Hibernate (or via
     * {@code new}) have a {@code null} field, so fall back to a context lookup to stay robust on any
     * instance.
     */
    private SecurityTokenService securityTokenService() {
        return securityTokenService != null ? securityTokenService : get(SecurityTokenService.class);
    }

    public abstract void configureSecurityEntity(S securityEntity);

    @Override
    public Uni<Void> createDefaultSecurity(Mutiny.StatelessSession session, ISystems<?, ?> system, UUID... identity) {
        // Per-row default security for SINGLE-entity creates (rules, products, involved parties, events,
        // resource items, mail classifications, etc.). Each step is fully reactive (no blocking await) and
        // idempotent (find-linked-token-or-create), so it is safe on the caller's session. This is fine for
        // the low-volume single-create paths that call it directly.
        //
        // 🔐 Security-flag gating (post-install secure-by-default): once the enterprise is installed and the
        // administrator + canonical security tokens exist, the call-scope security flag is ENABLED
        // (ActivityMasterConfiguration.isSecurityEnabled() — secure-by-default true). In that state every
        // single-entity create is SCOPE-RESTRICTED: the world-readable Everyone / Everywhere / Guests grants
        // are withheld (default-deny) and only the Administrators + System/Application/Plugin hierarchy
        // retains access. When the flag is DISABLED — explicitly cleared during enterprise install/bootstrap
        // — the historical world-readable default matrix is written instead, so reference data provisioned
        // during install stays public. NB: this gates only the LIVE single-create path; the stateless batch
        // path used by the installer (createDefaultSecurity(StatelessSession, …)) is intentionally NOT gated
        // and always provisions the public default matrix for canonical/reference rows.
        if (com.guicedee.activitymaster.fsdm.client.services.administration.ActivityMasterConfiguration.get()
                .isSecurityEnabled()) {
            // Scope-restricted default — no explicit per-record scope token (null): Administrators=CRUD,
            // Systems/Applications/Plugins=create/update/read, NO Everyone/Everywhere/Guests. Per-item
            // scoping remains the explicit opt-in via createScopeRestrictedSecurity(session, system, scope, …).
            return createScopeRestrictedSecurity(session, system, null, identity);
        }
        // ⚠️ Do NOT call this per row in a BULK loader (thousands of rows): it re-resolves the seven
        // group/folder tokens and round-trips per row (~21 round-trips/row). Bulk paths must instead use
        // ISecurityTokenService.applyDefaultSecurityToRows(...) (scan-free, for just-created rows) or
        // applyDefaultSecurityToTable(...) (idempotent full-table pass) on a stateless session — see the
        // geography GeographySecurityCollector for the per-session record/flush pattern.
        // Flush pending inserts first so the owning row (this) and any related rows are persisted before we
        // build their security tokens — otherwise the token's not-null FK ("base") can reference a still
        // transient value during bootstrap and fail at commit (outside this reactive chain).
        return io.smallrye.mutiny.Uni.createFrom()
                .voidItem()
                .chain(() -> createDefaultAdministratorSecurityAccess(session, system, identity))
                .chain(() -> createDefaultEveryoneSecurityAccess(session, system, identity))
                .chain(() -> createDefaultEverywhereSecurityAccess(session, system, identity))
                .chain(() -> createDefaultSystemsSecurityAccess(session, system, identity))
                .chain(() -> createDefaultApplicationsSecurityAccess(session, system, identity))
                .chain(() -> createDefaultPluginsSecurityAccess(session, system, identity))
                .chain(() -> createDefaultGuestReadSecurityAccess(session, system, identity))
                .replaceWithVoid()
                // Best-effort: per-row default security is for low-volume single-entity creates AFTER the
                // enterprise is bootstrapped. When it is invoked during install — before the canonical
                // security structure (the seven group/folder tokens) exists, or before the owning row has
                // been flushed (so its FK is still transient) — the corresponding rows are instead secured
                // by the stateless batch pass during install. In those "not ready yet" cases we skip rather
                // than fail; genuine errors still propagate.
                .onFailure()
                .recoverWithUni(t -> {
                    if (isSecurityNotApplicableYet(t)) {
                        log.debug(
                                "⏭️ Skipping per-row default security ({}): {}",
                                t.getClass().getSimpleName(),
                                t.getMessage());
                        return Uni.createFrom().voidItem();
                    }
                    return Uni.createFrom().failure(t);
                });
    }

    /**
     * @return {@code true} when {@code t} (or any cause) indicates the per-row default security cannot be
     * applied yet during bootstrap: the canonical security structure is missing
     * ({@link jakarta.persistence.NoResultException}) or the owning/related row is not yet persisted
     * (Hibernate transient/not-null property states). Such rows are secured by the stateless batch pass.
     */
    private static boolean isSecurityNotApplicableYet(Throwable t) {
        for (Throwable c = t; c != null && c.getCause() != c; c = c.getCause()) {
            if (c instanceof jakarta.persistence.NoResultException
                    || c instanceof org.hibernate.PropertyValueException
                    || c instanceof org.hibernate.TransientObjectException
                    || c instanceof org.hibernate.TransientPropertyValueException) {
                return true;
            }
        }
        return false;
    }

    /**
     * Batch, stateless-session variant of default-security creation. See
     * {@link com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.base.IWarehouseCoreTable#createDefaultSecurity(Mutiny.StatelessSession, ISystems, com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise, com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.activeflag.IActiveFlag, java.util.Map, java.util.UUID...)}.
     * <p>
     * Performs pure inserts on a {@link Mutiny.StatelessSession}: no first-level cache, no
     * dirty-checking, so the persistence context never grows regardless of how many rows are written.
     * All shared references (system/enterprise/active-flag/tokens) are supplied pre-resolved, so only
     * their identifiers are needed for the foreign keys.
     */
    @Override
    public Uni<Long> createDefaultSecurity(
            Mutiny.StatelessSession session,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise<?, ?> enterprise,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.activeflag.IActiveFlag<?, ?> activeFlag,
            java.util.Map<
                            String,
                            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<
                                    ?, ?>>
                    groupFolderTokens,
            UUID... identityToken) {
        return Uni.createFrom().deferred(() -> {
            List<S> rows = prepareDefaultSecurityRows(system, enterprise, activeFlag, groupFolderTokens);
            return rows.isEmpty()
                    ? Uni.createFrom().item(0L)
                    : session.insertAll(128, rows.toArray()).replaceWith((long) rows.size());
        });
    }

    /** Prepares the canonical default grants without I/O for ordered bulk insertion. */
    public List<S> prepareDefaultSecurityRows(
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise<?, ?> enterprise,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.activeflag.IActiveFlag<?, ?> activeFlag,
            java.util.Map<
                            String,
                            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<
                                    ?, ?>>
                    groupFolderTokens) {
        // Standard access policy per token key: {create, update, delete, read}
        record Grant(String key, boolean create, boolean update, boolean delete, boolean read) {}
        List<Grant> grants = List.of(
                new Grant(SECURITY_ADMINISTRATORS, true, true, true, true),
                new Grant(SECURITY_EVERYONE, false, false, false, false),
                new Grant(SECURITY_EVERYWHERE, false, false, false, true),
                new Grant(SECURITY_SYSTEMS, true, true, false, true),
                new Grant(SECURITY_APPLICATIONS, true, true, false, true),
                new Grant(SECURITY_PLUGINS, true, true, false, true),
                new Grant(SECURITY_GUESTS, false, false, false, true));

        List<S> rows = new ArrayList<>();
        for (Grant grant : grants) {
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?> token =
                    groupFolderTokens.get(grant.key());
            if (token == null) {
                continue;
            }
            S st = get(findPersistentSecurityClass());
            st.setSystemID(system);
            st.setOriginalSourceSystemID(system.getId());
            st.setOriginalSourceSystemUniqueID(java.util.UUID.fromString("00000000-0000-0000-0000-000000000000"));
            st.setEnterpriseID(enterprise);
            st.setActiveFlagID(activeFlag);
            st.setSecurityTokenID(token);
            st.setCreateAllowed(grant.create());
            st.setUpdateAllowed(grant.update());
            st.setDeleteAllowed(grant.delete());
            st.setReadAllowed(grant.read());
            // Links the security row back to this owning entity (sets the base FK).
            configureSecurityEntity(st);
            rows.add(st);
        }
        return rows;
    }

    @Override
    public Uni<Long> createSecurityGrant(
            Mutiny.StatelessSession session,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise<?, ?> enterprise,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.activeflag.IActiveFlag<?, ?> activeFlag,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?> token,
            boolean create,
            boolean update,
            boolean delete,
            boolean read,
            UUID... identityToken) {
        if (token == null) {
            return Uni.createFrom().item(0L);
        }
        // Single arbitrary-token grant row — mirrors one iteration of the default-matrix loop above, but
        // with caller-supplied grant flags and any (e.g. scope) token rather than the canonical seven.
        S st = get(findPersistentSecurityClass());
        st.setSystemID(system);
        st.setOriginalSourceSystemID(system.getId());
        st.setOriginalSourceSystemUniqueID(java.util.UUID.fromString("00000000-0000-0000-0000-000000000000"));
        st.setEnterpriseID(enterprise);
        st.setActiveFlagID(activeFlag);
        st.setSecurityTokenID(token);
        st.setCreateAllowed(create);
        st.setUpdateAllowed(update);
        st.setDeleteAllowed(delete);
        st.setReadAllowed(read);
        // Links the security row back to this owning entity (sets the base FK).
        configureSecurityEntity(st);
        return st.builder(session).persist().replaceWith(1L);
    }

    @Override
    public Uni<Long> createScopeRestrictedSecurity(
            Mutiny.StatelessSession session,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise<?, ?> enterprise,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.activeflag.IActiveFlag<?, ?> activeFlag,
            java.util.Map<
                            String,
                            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<
                                    ?, ?>>
                    groupFolderTokens,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            UUID... identityToken) {
        // Scope-restricted matrix: NO Everyone / Everywhere / Guests grants (those rows are intentionally
        // omitted → default-deny), so the record is NOT world-readable. Only Administrators and the
        // System/Application/Plugin folders retain access, PLUS a read grant for the supplied scope token —
        // so only identity tokens located at that scope node OR BELOW it (whose upward climb reaches the
        // scope token) may read the record.
        record Grant(String key, boolean create, boolean update, boolean delete, boolean read) {}
        List<Grant> grants = List.of(
                new Grant(SECURITY_ADMINISTRATORS, true, true, true, true),
                new Grant(SECURITY_SYSTEMS, true, true, false, true),
                new Grant(SECURITY_APPLICATIONS, true, true, false, true),
                new Grant(SECURITY_PLUGINS, true, true, false, true));
        Uni<Long> chain = Uni.createFrom().item(0L);

        // Validate the complete required matrix before writing. One Hibernate session
        // must sequence its asynchronous writes; an invoke callback would discard each Uni.
        if (groupFolderTokens == null
                || grants.stream().anyMatch(grant -> groupFolderTokens.get(grant.key()) == null)) {
            return Uni.createFrom()
                    .failure(new IllegalStateException("Required restricted security folders unavailable"));
        }
        for (Grant grant : grants) {
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?> token =
                    groupFolderTokens.get(grant.key());
            chain = chain.chain(total -> createSecurityGrant(
                            session,
                            system,
                            enterprise,
                            activeFlag,
                            token,
                            grant.create(),
                            grant.update(),
                            grant.delete(),
                            grant.read(),
                            identityToken)
                    .map(perRow -> total + perRow)
                    .onItem()
                    .invoke(perRow -> log.debug("Created {} default security rows for token {}", perRow, grant.key())));
        }
        // The scope read-grant: the only path by which scoped identities (and their descendants) may read.
        if (scopeToken != null) {
            chain = chain.chain(total -> createSecurityGrant(
                            session,
                            system,
                            enterprise,
                            activeFlag,
                            scopeToken,
                            false,
                            false,
                            false,
                            true,
                            identityToken)
                    .map(perRow -> total + perRow));
        }
        return chain;
    }

    /** Grouped grants are supported only for an unscoped protected identification relation. */
    @Override
    public Uni<Long> createScopeRestrictedSecurityGrouped(
            Mutiny.StatelessSession session,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise<?, ?> enterprise,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.activeflag.IActiveFlag<?, ?> activeFlag,
            java.util.Map<
                            String,
                            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<
                                    ?, ?>>
                    groupFolderTokens,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            UUID... identityToken) {
        if (scopeToken != null
                || !(this
                        instanceof
                        com.guicedee.activitymaster.fsdm.db.entities.involvedparty
                                .InvolvedPartyXInvolvedPartyIdentificationType))
            return createScopeRestrictedSecurity(
                    session, system, enterprise, activeFlag, groupFolderTokens, scopeToken, identityToken);
        if (groupFolderTokens == null
                || java.util.List.of(SECURITY_ADMINISTRATORS, SECURITY_SYSTEMS, SECURITY_APPLICATIONS, SECURITY_PLUGINS)
                        .stream()
                        .anyMatch(key -> groupFolderTokens.get(key) == null))
            return Uni.createFrom()
                    .failure(new IllegalStateException("Required restricted security folders unavailable"));
        return insertProtectedIdentificationGrantsTogether(session, system, enterprise, activeFlag, groupFolderTokens);
    }

    /** Grouped form of the existing four-grant protected identification relation. */
    private Uni<Long> insertProtectedIdentificationGrantsTogether(
            Mutiny.StatelessSession session,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise<?, ?> enterprise,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.activeflag.IActiveFlag<?, ?> activeFlag,
            java.util.Map<
                            String,
                            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<
                                    ?, ?>>
                    groups) {
        var keys = List.of(SECURITY_ADMINISTRATORS, SECURITY_SYSTEMS, SECURITY_APPLICATIONS, SECURITY_PLUGINS);
        var sql = new StringBuilder(
                "insert into party.involvedpartyxinvolvedpartyidentificationtypesecuritytoken "
                        + "(involvedpartyxinvolvedpartyidentificationtypesecuritytokenid,involvedpartyxinvolvedpartyidentificationtypeid,activeflagid,enterpriseid,systemid,originalsourcesystemid,originalsourcesystemuniqueid,securitytokenid,createallowed,updateallowed,deleteallowed,readallowed,effectivefromdate,effectivetodate,warehousecreatedtimestamp,warehouselastupdatedtimestamp,warehousefromdate) values ");
        for (int i = 0; i < keys.size(); i++) {
            if (i > 0) sql.append(',');
            sql.append("(:id")
                    .append(i)
                    .append(",:base,:flag,:enterprise,:system,:system,:origin,:principal")
                    .append(i)
                    .append(",1,1,")
                    .append(i == 0 ? 1 : 0)
                    .append(",1,:from")
                    .append(i)
                    .append(",:to")
                    .append(i)
                    .append(",:created")
                    .append(i)
                    .append(",:updated")
                    .append(i)
                    .append(",:date")
                    .append(i)
                    .append(')');
        }
        var query = session.createNativeQuery(sql.toString())
                .setParameter("base", getId())
                .setParameter("flag", activeFlag.getId())
                .setParameter("enterprise", enterprise.getId())
                .setParameter("system", system.getId())
                .setParameter("origin", new UUID(0, 0));
        for (int i = 0; i < keys.size(); i++) {
            var defaults = new com.guicedee.activitymaster.fsdm.db.entities.involvedparty
                    .InvolvedPartyXInvolvedPartyIdentificationTypeSecurityToken();
            query.setParameter("id" + i, defaults.getId())
                    .setParameter("principal" + i, groups.get(keys.get(i)).getId())
                    .setParameter("from" + i, defaults.getEffectiveFromDate())
                    .setParameter("to" + i, defaults.getEffectiveToDate())
                    .setParameter("created" + i, defaults.getWarehouseCreatedTimestamp())
                    .setParameter("updated" + i, defaults.getWarehouseLastUpdatedTimestamp())
                    .setParameter("date" + i, defaults.getWarehouseFromDate());
        }
        return query.executeUpdate().map(count -> {
            if (count != keys.size())
                throw new IllegalStateException("Protected identification grant insert was incomplete");
            return (long) count;
        });
    }

    /**
     * <strong>Live-session</strong> scope-restricted security for a <em>single just-created</em> record
     * (e.g. a classification created on the caller's session, not yet committed). The stateless batch
     * variant cannot be used in that case because it opens a separate transaction that cannot see the
     * uncommitted row (FK to {@code base} would fail). This mirrors the live
     * {@link #createDefaultSecurity(Mutiny.StatelessSession, ISystems, UUID...)} find-or-create pattern, but writes
     * the restricted matrix: Administrators=CRUD, Systems/Applications/Plugins=create/update/read,
     * <strong>no</strong> Everyone/Everywhere/Guests grants (→ not world-readable), and {@code scopeToken}=read.
     */
    public Uni<Void> createScopeRestrictedSecurity(
            Mutiny.StatelessSession session,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?>
                    scopeToken,
            java.util.UUID... identity) {
        // Flush first so this owning row is persisted before its security rows reference it (base FK).
        return io.smallrye.mutiny.Uni.createFrom()
                .voidItem()
                .chain(() -> securityTokenService()
                        .getAdministratorsFolder(session, system, identity)
                        .chain(admin -> grantOnLiveSession(session, system, admin, true, true, true, true)))
                .chain(() -> securityTokenService()
                        .getSystemsFolder(session, system, identity)
                        .chain(sys -> grantOnLiveSession(session, system, sys, true, true, false, true)))
                .chain(() -> securityTokenService()
                        .getApplicationsFolder(session, system, identity)
                        .chain(app -> grantOnLiveSession(session, system, app, true, true, false, true)))
                .chain(() -> securityTokenService()
                        .getPluginsFolder(session, system, identity)
                        .chain(plugin -> grantOnLiveSession(session, system, plugin, true, true, false, true)))
                .chain(() -> scopeToken == null
                        ? Uni.createFrom().item((S) null)
                        : grantOnLiveSession(session, system, scopeToken, false, false, false, true))
                // Restricted runtime creation must not defer security to a later bootstrap pass.
                .replaceWithVoid();
    }

    /**
     * Find-or-create a single grant row linking {@code token} to this record on the LIVE session, with the
     * supplied flags. Shared by the live scope-restricted matrix.
     */
    private Uni<S> grantOnLiveSession(
            Mutiny.StatelessSession session,
            ISystems<?, ?> system,
            com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.security.ISecurityToken<?, ?> token,
            boolean create,
            boolean update,
            boolean delete,
            boolean read) {
        if (token == null) {
            return Uni.createFrom()
                    .failure(new IllegalStateException("Required restricted security token unavailable"));
        }
        S stAdmin = get(findPersistentSecurityClass());
        QueryBuilderSecurities<?, ?, ?> securities = stAdmin.builder(session);
        return securities
                .findLinkedSecurityToken((SecurityToken) token, this)
                .inDateRange()
                .setReturnFirst(true)
                .get()
                .onItemOrFailure()
                .transformToUni((result, throwable) -> {
                    if (throwable != null && !(throwable instanceof jakarta.persistence.NoResultException)) {
                        return Uni.createFrom().failure(throwable);
                    }
                    if (throwable instanceof jakarta.persistence.NoResultException) {
                        S stEntity = get(findPersistentSecurityClass());
                        configureDefaultsForNewToken(stEntity, system);
                        stEntity.setSecurityTokenID(token);
                        stEntity.setCreateAllowed(create);
                        stEntity.setUpdateAllowed(update);
                        stEntity.setDeleteAllowed(delete);
                        stEntity.setReadAllowed(read);
                        configureSecurityEntity(stEntity);
                        return session.insert(stEntity).replaceWith(stEntity);
                    }
                    if (result == null) {
                        return Uni.createFrom()
                                .failure(new IllegalStateException("Restricted security lookup returned no result"));
                    }
                    return Uni.createFrom().item((S) result);
                });
    }

    /**
     * Stateless variant of {@link #countDefaultSecurity(Mutiny.StatelessSession)} — a scalar COUNT of this row's
     * in-date-range security links (no entity hydration), safe on a {@link Mutiny.StatelessSession}.
     */
    public Uni<Long> countDefaultSecurity(Mutiny.StatelessSession session) {
        return defaultSecurityQuery(session).getCount();
    }

    @Override
    public Uni<Boolean> hasDefaultSecurity(Mutiny.StatelessSession session) {
        return defaultSecurityQuery(session).exists();
    }

    private QueryBuilderSecurities<?, ?, ?> defaultSecurityQuery(Mutiny.StatelessSession session) {
        S security = get(findPersistentSecurityClass());
        QueryBuilderSecurities<?, ?, ?> query = security.builder(session);
        return query.findLinkedSecurityTokens(this).inDateRange();
    }

    /**
     * Projects the ids of all in-date-range rows of this entity's table as a scalar list — no entity
     * hydration, so it is safe to read an entire {@code @Cacheable} + eager-FK table on a
     * {@link Mutiny.StatelessSession}. Used by the stateless apply-default-security pass.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Uni<java.util.List<I>> allInDateRowIds(Mutiny.StatelessSession session) {
        Q b = builder(session);
        b.inDateRange();
        b.selectColumn((jakarta.persistence.metamodel.Attribute) b.getAttribute("id"));
        return (Uni) b.getAll(UUID.class);
    }

    /**
     * Reads the owning-entity id from a security row. The {@code base} back-reference is declared
     * (typed) on each concrete security entity rather than on {@link WarehouseSecurityTable}, so it is
     * accessed reflectively here to keep this generic superclass free of an interface-wide ripple.
     */
    private UUID extractBaseId(S row) {
        try {
            Object base = row.getClass().getMethod("getBase").invoke(row);
            if (base instanceof WarehouseBaseTable<?, ?, ?> baseTable) {
                return (UUID) baseTable.getId();
            }
        } catch (ReflectiveOperationException e) {
            log.debug(
                    "Unable to resolve base id for security row {}: {}",
                    row.getClass().getSimpleName(),
                    e.getMessage());
        }
        return null;
    }

    // ---- Stateless (Mutiny.StatelessSession) twins of the per-row security-read checks. The applicable
    // token set is resolved via the stateless getApplicableSecurityTokenIds (native SQL — fully
    // stateless-safe); the security-row scan mirrors the managed logic on the stateless builder. ----

    @Override
    public Uni<Boolean> canRead(Mutiny.StatelessSession session, ISystems<?, ?> system, UUID... identityToken) {
        return hasGrant(session, system, row -> row.isReadAllowed(), identityToken);
    }

    @Override
    public Uni<Boolean> canWrite(Mutiny.StatelessSession session, ISystems<?, ?> system, UUID... identityToken) {
        return hasGrant(session, system, row -> row.isCreateAllowed() || row.isUpdateAllowed(), identityToken);
    }

    @Override
    public Uni<java.util.Set<UUID>> readableIds(
            Mutiny.StatelessSession session, ISystems<?, ?> system, UUID... identityToken) {
        return get(SecurityTokenService.class)
                .getApplicableSecurityTokenIds(session, system, identityToken)
                .chain(applicable -> {
                    if (applicable == null || applicable.isEmpty()) {
                        return Uni.createFrom().item(java.util.Collections.<UUID>emptySet());
                    }
                    S stAdmin = get(findPersistentSecurityClass());
                    QueryBuilderSecurities<?, ?, ?> securities = stAdmin.builder(session);
                    return securities.inDateRange().getAll().map(rows -> {
                        java.util.Set<UUID> ids = new java.util.LinkedHashSet<>();
                        for (Object o : rows) {
                            @SuppressWarnings("unchecked")
                            S row = (S) o;
                            var token = row.getSecurityTokenID();
                            if (token != null && applicable.contains(token.getId()) && row.isReadAllowed()) {
                                UUID baseId = extractBaseId(row);
                                if (baseId != null) {
                                    ids.add(baseId);
                                }
                            }
                        }
                        return ids;
                    });
                });
    }

    private Uni<Boolean> hasGrant(
            Mutiny.StatelessSession session,
            ISystems<?, ?> system,
            java.util.function.Predicate<S> grant,
            UUID... identityToken) {
        return get(SecurityTokenService.class)
                .getApplicableSecurityTokenIds(session, system, identityToken)
                .chain(applicable -> {
                    if (applicable == null || applicable.isEmpty()) {
                        return Uni.createFrom().item(false);
                    }
                    S stAdmin = get(findPersistentSecurityClass());
                    QueryBuilderSecurities<?, ?, ?> securities = stAdmin.builder(session);
                    return securities
                            .findLinkedSecurityTokens(this)
                            .inDateRange()
                            .getAll()
                            .map(rows -> {
                                for (Object o : rows) {
                                    @SuppressWarnings("unchecked")
                                    S row = (S) o;
                                    var token = row.getSecurityTokenID();
                                    if (token != null && applicable.contains(token.getId()) && grant.test(row)) {
                                        return true;
                                    }
                                }
                                return false;
                            });
                });
    }

    public Uni<Void> updateSecurity(Mutiny.StatelessSession session, J newCoreTable, Systems system) {
        log.trace("🔄 Updating security for table with system: {}", system.getName());

        S stAdmin = get(findPersistentSecurityClass());
        QueryBuilderSecurities<?, ?, ?> securities = stAdmin.builder(session);

        return securities.findLinkedSecurityTokens(this).inDateRange().getAll().chain(result -> {
            log.debug("📋 Found {} security tokens to update sequentially", result.size());

            // Start with a completed Uni to begin the chain
            Uni<Void> sequentialChain = Uni.createFrom().voidItem();

            // Process each token sequentially by chaining operations
            for (Object exist : result) {
                final S existingToken = (S) exist;
                existingToken.setId(null);
                configureDefaultsForNewToken(existingToken, system);

                // Add this operation to the chain
                sequentialChain = sequentialChain.chain(() -> {
                    log.debug("🔄 Updating security token sequentially");
                    return session.insert(existingToken)
                            .onItem()
                            .invoke(() -> log.debug("✅ Security token updated successfully"))
                            .onFailure()
                            .invoke(error ->
                                    log.error("❌ Failed to update security token: {}", error.getMessage(), error))
                            .replaceWithVoid();
                });
            }

            // Return the complete chain
            return sequentialChain
                    .onItem()
                    .invoke(() -> log.debug("✅ All security tokens updated successfully"))
                    .onFailure()
                    .invoke(error -> log.error("❌ Error updating security tokens: {}", error.getMessage(), error));
        });
    }

    private Uni<S> createDefaultAdministratorSecurityAccess(
            Mutiny.StatelessSession session, ISystems<?, ?> system, java.util.UUID... identity) {
        log.debug("🔧 Creating default administrator security access");

        S stAdmin = get(findPersistentSecurityClass());
        return securityTokenService()
                .getAdministratorsFolder(session, system, identity)
                .chain(administrators -> {
                    QueryBuilderSecurities<?, ?, ?> securities = stAdmin.builder(session);
                    return securities
                            .findLinkedSecurityToken((SecurityToken) administrators, this)
                            .inDateRange()
                            .setReturnFirst(true)
                            .get()
                            .onFailure()
                            .recoverWithUni(() -> {
                                log.debug("🔧 Creating new administrator security token");
                                S stEntity = get(findPersistentSecurityClass());
                                configureDefaultsForNewToken(stEntity, system);
                                stEntity.setSecurityTokenID(administrators);
                                stEntity.setCreateAllowed(true);
                                stEntity.setUpdateAllowed(true);
                                stEntity.setDeleteAllowed(true);
                                stEntity.setReadAllowed(true);
                                // Set the not-null "base" FK to this row BEFORE persisting so the insert is valid.
                                configureSecurityEntity(stEntity);

                                return (Uni) session.insert(stEntity).replaceWith(stEntity);
                            })
                            .chain(result -> {
                                if (result instanceof Uni) {
                                    return (Uni<S>) result;
                                }
                                log.debug("✅ Administrator security token already exists");
                                return Uni.createFrom().item((S) result);
                            });
                });
    }

    private Uni<S> createDefaultEveryoneSecurityAccess(
            Mutiny.StatelessSession session, ISystems<?, ?> system, java.util.UUID... identity) {
        log.debug("🔧 Creating default everyone security access with session");

        S stAdmin = get(findPersistentSecurityClass());
        return (Uni) get(SecurityTokenService.class)
                .getEveryoneGroup(session, system, identity)
                .chain(everyoneGroup -> {
                    QueryBuilderSecurities<?, ?, ?> securities = stAdmin.builder(session);

                    return securities
                            .findLinkedSecurityToken((SecurityToken) everyoneGroup, this)
                            // .inActiveRange(enterprise)
                            .inDateRange()
                            .setReturnFirst(true)
                            .get()
                            .onItemOrFailure()
                            .transformToUni((result, throwable) -> {
                                if (throwable != null) {
                                    log.debug("🔧 Creating new everyone security token");
                                    S stEntity = get(findPersistentSecurityClass());
                                    configureDefaultsForNewToken(stEntity, system);
                                    stEntity.setSecurityTokenID(everyoneGroup);
                                    stEntity.setCreateAllowed(false);
                                    stEntity.setUpdateAllowed(false);
                                    stEntity.setDeleteAllowed(false);
                                    stEntity.setReadAllowed(false);

                                    // Set the not-null "base" FK to this row BEFORE persisting so the insert is valid.
                                    configureSecurityEntity(stEntity);
                                    log.debug("✅ Everyone security token created successfully");
                                    return session.insert(stEntity).replaceWith(stEntity);
                                } else {
                                    log.debug("✅ Everyone security token already exists");
                                    return Uni.createFrom().item((S) result);
                                }
                            });
                });
    }

    private Uni<S> createDefaultEverywhereSecurityAccess(
            Mutiny.StatelessSession session, ISystems<?, ?> system, java.util.UUID... identity) {
        log.debug("🔧 Creating default everywhere security access with session");

        S stAdmin = get(findPersistentSecurityClass());
        return get(SecurityTokenService.class)
                .getEverywhereGroup(session, system, identity)
                .chain(everywhereGroup -> {
                    @SuppressWarnings("rawtypes")
                    QueryBuilderSecurities securities = stAdmin.builder(session);

                    return securities
                            .findLinkedSecurityToken((SecurityToken) everywhereGroup, this)
                            // .inActiveRange(enterprise)
                            .inDateRange()
                            .setReturnFirst(true)
                            .get()
                            .onItemOrFailure()
                            .transformToUni((result, throwable) -> {
                                if (throwable != null) {
                                    log.debug("🔧 Creating new everywhere security token");
                                    S stEntity = get(findPersistentSecurityClass());
                                    configureDefaultsForNewToken(stEntity, system);
                                    stEntity.setSecurityTokenID(everywhereGroup);
                                    stEntity.setCreateAllowed(false);
                                    stEntity.setUpdateAllowed(false);
                                    stEntity.setDeleteAllowed(false);
                                    stEntity.setReadAllowed(true);

                                    // Set the not-null "base" FK to this row BEFORE persisting so the insert is valid.
                                    configureSecurityEntity(stEntity);
                                    log.debug("✅ Everywhere security token created successfully");
                                    return session.insert(stEntity).replaceWith(stEntity);
                                } else {
                                    log.debug("✅ Everywhere security token already exists");
                                    return Uni.createFrom().item((S) result);
                                }
                            });
                });
    }

    private Uni<S> createDefaultSystemsSecurityAccess(
            Mutiny.StatelessSession session, ISystems<?, ?> system, java.util.UUID... identity) {
        log.debug("🔧 Creating default systems security access with session");

        S stAdmin = get(findPersistentSecurityClass());
        return get(SecurityTokenService.class)
                .getSystemsFolder(session, system, identity)
                .chain(systemsFolder -> {
                    @SuppressWarnings("rawtypes")
                    QueryBuilderSecurities securities = stAdmin.builder(session);

                    return securities
                            .findLinkedSecurityToken((SecurityToken) systemsFolder, this)
                            // .inActiveRange(enterprise)
                            .inDateRange()
                            .setReturnFirst(true)
                            .get()
                            .onItemOrFailure()
                            .transformToUni((result, throwable) -> {
                                if (throwable != null) {
                                    log.debug("🔧 Creating new systems security token");
                                    S stEntity = get(findPersistentSecurityClass());
                                    configureDefaultsForNewToken(stEntity, system);
                                    stEntity.setSecurityTokenID(systemsFolder);
                                    stEntity.setCreateAllowed(true);
                                    stEntity.setUpdateAllowed(true);
                                    stEntity.setDeleteAllowed(false);
                                    stEntity.setReadAllowed(true);

                                    // Set the not-null "base" FK to this row BEFORE persisting so the insert is valid.
                                    configureSecurityEntity(stEntity);
                                    log.debug("✅ Systems security token created successfully");
                                    return session.insert(stEntity).replaceWith(stEntity);
                                } else {
                                    log.debug("✅ Systems security token already exists");
                                    return Uni.createFrom().item((S) result);
                                }
                            });
                });
    }

    private Uni<S> createDefaultApplicationsSecurityAccess(
            Mutiny.StatelessSession session, ISystems<?, ?> system, java.util.UUID... identity) {
        log.debug("🔧 Creating default applications security access with session");

        S stAdmin = get(findPersistentSecurityClass());
        return get(SecurityTokenService.class)
                .getApplicationsFolder(session, system, identity)
                .chain(applicationsFolder -> {
                    @SuppressWarnings("rawtypes")
                    QueryBuilderSecurities securities = stAdmin.builder(session);

                    return securities
                            .findLinkedSecurityToken((SecurityToken) applicationsFolder, this)
                            // .inActiveRange(enterprise)
                            .inDateRange()
                            .setReturnFirst(true)
                            .get()
                            .onItemOrFailure()
                            .transformToUni((result, throwable) -> {
                                if (throwable != null) {
                                    log.debug("🔧 Creating new applications security token");
                                    S stEntity = get(findPersistentSecurityClass());
                                    configureDefaultsForNewToken(stEntity, system);
                                    stEntity.setSecurityTokenID(applicationsFolder);
                                    stEntity.setCreateAllowed(true);
                                    stEntity.setUpdateAllowed(true);
                                    stEntity.setDeleteAllowed(false);
                                    stEntity.setReadAllowed(true);

                                    // Set the not-null "base" FK to this row BEFORE persisting so the insert is valid.
                                    configureSecurityEntity(stEntity);
                                    log.debug("✅ Applications security token created successfully");
                                    return session.insert(stEntity).replaceWith(stEntity);
                                } else {
                                    log.debug("✅ Applications security token already exists");
                                    return Uni.createFrom().item((S) result);
                                }
                            });
                });
    }

    private Uni<S> createDefaultPluginsSecurityAccess(
            Mutiny.StatelessSession session, ISystems<?, ?> system, java.util.UUID... identity) {
        log.debug("🔧 Creating default plugins security access with session");

        S stAdmin = get(findPersistentSecurityClass());
        return get(SecurityTokenService.class)
                .getPluginsFolder(session, system, identity)
                .chain(pluginsFolder -> {
                    @SuppressWarnings("rawtypes")
                    QueryBuilderSecurities securities = stAdmin.builder(session);

                    return securities
                            .findLinkedSecurityToken((SecurityToken) pluginsFolder, this)
                            // .inActiveRange(enterprise)
                            .inDateRange()
                            .setReturnFirst(true)
                            .get()
                            .onItemOrFailure()
                            .transformToUni((result, throwable) -> {
                                if (throwable != null) {
                                    log.debug("🔧 Creating new plugins security token");
                                    S stEntity = get(findPersistentSecurityClass());
                                    configureDefaultsForNewToken(stEntity, system);
                                    stEntity.setSecurityTokenID(pluginsFolder);
                                    stEntity.setCreateAllowed(true);
                                    stEntity.setUpdateAllowed(true);
                                    stEntity.setDeleteAllowed(false);
                                    stEntity.setReadAllowed(true);

                                    // Set the not-null "base" FK to this row BEFORE persisting so the insert is valid.
                                    configureSecurityEntity(stEntity);
                                    log.debug("✅ Plugins security token created successfully");
                                    return session.insert(stEntity).replaceWith(stEntity);
                                } else {
                                    log.debug("✅ Plugins security token already exists");
                                    return Uni.createFrom().item((S) result);
                                }
                            });
                });
    }

    private Uni<S> createDefaultGuestReadSecurityAccess(
            Mutiny.StatelessSession session, ISystems<?, ?> system, java.util.UUID... identity) {
        log.debug("🔧 Creating default guest read security access with session");

        S stAdmin = get(findPersistentSecurityClass());
        return get(SecurityTokenService.class)
                .getGuestsFolder(session, system, identity)
                .chain(guestsFolder -> {
                    @SuppressWarnings("rawtypes")
                    QueryBuilderSecurities securities = stAdmin.builder(session);

                    return securities
                            .findLinkedSecurityToken((SecurityToken) guestsFolder, this)
                            // .inActiveRange(enterprise)
                            .inDateRange()
                            .setReturnFirst(true)
                            .get()
                            .onItemOrFailure()
                            .transformToUni((result, throwable) -> {
                                if (throwable != null) {
                                    log.debug("🔧 Creating new guest read security token");
                                    S stEntity = get(findPersistentSecurityClass());
                                    configureDefaultsForNewToken(stEntity, system);
                                    stEntity.setSecurityTokenID(guestsFolder);
                                    stEntity.setCreateAllowed(false);
                                    stEntity.setUpdateAllowed(false);
                                    stEntity.setDeleteAllowed(false);
                                    stEntity.setReadAllowed(true);

                                    // Set the not-null "base" FK to this row BEFORE persisting so the insert is valid.
                                    configureSecurityEntity(stEntity);
                                    log.debug("✅ Guest read security token created successfully");
                                    return session.insert(stEntity).replaceWith(stEntity);
                                } else {
                                    log.debug("✅ Guest read security token already exists");
                                    return Uni.createFrom().item((S) result);
                                }
                            });
                });
    }

    @SuppressWarnings("unchecked")
    protected Class<S> findPersistentSecurityClass() {
        return (Class<S>) ((ParameterizedType) getClass().getGenericSuperclass()).getActualTypeArguments()[3];
    }

    protected void configureDefaultsForNewToken(S stAdmin, ISystems<?, ?> system) {
        stAdmin.setSystemID(system);
        stAdmin.setActiveFlagID(((Systems) system).getActiveFlagID());
        stAdmin.setOriginalSourceSystemID(system);
        stAdmin.setOriginalSourceSystemUniqueID(java.util.UUID.fromString("00000000-0000-0000-0000-000000000000"));
        stAdmin.setEnterpriseID(system.getEnterprise());
    }

    public Uni<S> createDefaultGuestNoSecurityAccess(
            Mutiny.StatelessSession session, ISystems<?, ?> system, java.util.UUID... identity) {
        log.debug("🎭 Creating default guest no-security access token for system: {}", system.getName());

        return securityTokenService().getGuestsFolder(session, system, identity).chain(administrators -> {
            S stAdmin = get(findPersistentSecurityClass());

            @SuppressWarnings("rawtypes")
            QueryBuilderSecurities securities = stAdmin.builder(session);

            return securities
                    .findLinkedSecurityToken((SecurityToken) administrators, this)
                    .inDateRange()
                    .setReturnFirst(true)
                    .get()
                    .onFailure()
                    .recoverWithItem(() -> {
                        // Create new token if not found
                        S stEntity = get(findPersistentSecurityClass());
                        configureDefaultsForNewToken(stEntity, system);
                        stEntity.setSecurityTokenID(administrators);
                        stEntity.setCreateAllowed(false);
                        stEntity.setUpdateAllowed(false);
                        stEntity.setDeleteAllowed(false);
                        stEntity.setReadAllowed(false);

                        return session.insert(stEntity).chain(persisted -> {
                            configureSecurityEntity(stEntity);
                            log.debug("✅ Guest no-security token created successfully");
                            return Uni.createFrom().item(stEntity);
                        });
                    })
                    .chain(result -> {
                        if (result instanceof Uni) {
                            return (Uni<S>) result;
                        }
                        return Uni.createFrom().item((S) result);
                    });
        });
    }
}
