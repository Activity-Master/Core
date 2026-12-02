package com.guicedee.activitymaster.fsdm.db.entities.resourceitem;

import com.fasterxml.jackson.annotation.*;
import com.guicedee.activitymaster.fsdm.client.services.IActiveFlagService;
import com.guicedee.activitymaster.fsdm.client.services.IResourceItemService;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.IWarehouseRelationshipClassificationTable;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.IWarehouseRelationshipTable;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.activeflag.IActiveFlag;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.classifications.IClassification;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.resourceitem.IResourceData;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.resourceitem.IResourceItem;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.resourceitem.IResourceItemType;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.systems.ISystems;
import com.guicedee.activitymaster.fsdm.db.abstraction.WarehouseSCDTable;
import com.guicedee.activitymaster.fsdm.db.entities.address.AddressXResourceItem;
import com.guicedee.activitymaster.fsdm.db.entities.arrangement.ArrangementXResourceItem;
import com.guicedee.activitymaster.fsdm.db.entities.classifications.ClassificationDataConceptXResourceItem;
import com.guicedee.activitymaster.fsdm.db.entities.classifications.ClassificationXResourceItem;
import com.guicedee.activitymaster.fsdm.db.entities.events.EventXResourceItem;
import com.guicedee.activitymaster.fsdm.db.entities.geography.GeographyXResourceItem;
import com.guicedee.activitymaster.fsdm.db.entities.involvedparty.InvolvedPartyXResourceItem;
import com.guicedee.activitymaster.fsdm.db.entities.product.ProductXResourceItem;
import com.guicedee.activitymaster.fsdm.db.entities.resourceitem.builders.ResourceItemQueryBuilder;
import com.guicedee.activitymaster.fsdm.systems.ActiveFlagSystem;
import com.guicedee.client.IGuiceContext;
import io.smallrye.mutiny.Uni;
import jakarta.persistence.*;
import jakarta.validation.constraints.Size;
import jakarta.xml.bind.annotation.XmlRootElement;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.extern.log4j.Log4j2;
import org.hibernate.reactive.mutiny.Mutiny;

import java.io.Serial;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.entityassist.enumerations.Operand.Equals;
import static com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility.ANY;
import static com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility.NONE;
import static com.guicedee.activitymaster.fsdm.client.services.builders.IQueryBuilderSCD.convertToUTCDateTime;
import static jakarta.persistence.FetchType.EAGER;

/**
 * @author Marc Magon
 * @version 1.0
 * @since 07 Dec 2016
 */
@SuppressWarnings({"unused", "rawtypes"})
@Entity
@Table(schema = "resource", name = "resourceitem")
@XmlRootElement
@Access(AccessType.FIELD)
@JsonInclude(JsonInclude.Include.NON_EMPTY)
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonAutoDetect(fieldVisibility = ANY, getterVisibility = NONE, setterVisibility = NONE)
@JsonIdentityInfo(generator = ObjectIdGenerators.PropertyGenerator.class, property = "id")
@Log4j2
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ResourceItem
        extends WarehouseSCDTable<ResourceItem, ResourceItemQueryBuilder, UUID, ResourceItemSecurityToken>
        implements IResourceItem<ResourceItem, ResourceItemQueryBuilder> {
    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @Column(nullable = false, name = "ResourceItemID")
    @JsonValue
    private UUID id;

    @Basic(optional = false, fetch = EAGER)
    @Column(nullable = false, name = "ResourceItemDataType", length = 150)
    @Size(max = 150)
    private String resourceItemDataType;

    @OneToMany(
            mappedBy = "resourceItemID",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private List<ResourceItemXClassification> classifications;

    @OneToMany(
            mappedBy = "resourceItemID",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private List<ResourceItemXResourceItemType> types;

    @OneToMany(
            mappedBy = "resourceItemID",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private List<InvolvedPartyXResourceItem> parties;

    @OneToMany(
            mappedBy = "resourceItemID",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private List<ArrangementXResourceItem> arrangements;

    @OneToOne(
            mappedBy = "resource",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private ResourceItemData data;

    @OneToMany(
            mappedBy = "resourceItemID",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private List<AddressXResourceItem> addresses;

    @OneToMany(
            mappedBy = "resourceItemID",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private List<EventXResourceItem> events;

    @OneToMany(
            mappedBy = "resourceItemID",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private List<ProductXResourceItem> products;

    @OneToMany(
            mappedBy = "resourceItemID",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private List<ClassificationDataConceptXResourceItem> concept;

    @OneToMany(
            mappedBy = "resourceItemID",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private List<ClassificationXResourceItem> classificationXResourceItemList;

    @OneToMany(
            mappedBy = "base",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private List<ResourceItemSecurityToken> securities;

    @OneToMany(
            mappedBy = "resourceItemID",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private List<GeographyXResourceItem> geographies;

    @Override
    public void configureSecurityEntity(ResourceItemSecurityToken securityEntity) {
        securityEntity.setBase(this);
    }

    @Override
    public Uni<byte[]> getData(Mutiny.StatelessSession session, UUID... identityToken) {
        com.guicedee.activitymaster.fsdm.ResourceItemJsonStore jsonStore =
                IGuiceContext.get(com.guicedee.activitymaster.fsdm.ResourceItemJsonStore.class);
        if (jsonStore.isEnabled()) {
            return jsonStore
                    .fetch(getId())
                    .chain(jsonBytes ->
                            jsonBytes != null ? Uni.createFrom().item(jsonBytes) : relationalGetData(session));
        }
        return relationalGetData(session);
    }

    private Uni<byte[]> relationalGetData(Mutiny.StatelessSession session) {
        if (!"Document".equals(resourceItemDataType)) {
            return session.find(ResourceItemDataValue.class, getId())
                    .map(value -> unzip(value == null ? new byte[0] : value.getData()))
                    .onFailure()
                    .recoverWithItem(new byte[0]);
        }
        // Document revisions use an SCD classification pointing directly at an immutable data value.
        return session.createNativeQuery(
                        "select cast(x.value as uuid) from resource.resourceitemxclassification x"
                                + " join classification.classification c on c.classificationid=x.classificationid"
                                + " where x.resourceitemid=:id and x.enterpriseid=:enterprise and x.systemid=:system"
                                + " and c.enterpriseid=x.enterpriseid and c.systemid=x.systemid and c.classificationname='DocumentVersion'"
                                + " and x.effectivefromdate<=statement_timestamp() and x.effectivetodate>statement_timestamp()"
                                + " and c.effectivefromdate<=statement_timestamp() and c.effectivetodate>statement_timestamp()"
                                + " and exists (select 1 from dbo.activeflag f where f.activeflagid=x.activeflagid and f.allowaccess=1)"
                                + " and exists (select 1 from dbo.activeflag f where f.activeflagid=c.activeflagid and f.allowaccess=1)",
                        UUID.class)
                .setParameter("id", getId())
                .setParameter("enterprise", getEnterpriseID().getId())
                .setParameter("system", getSystemID().getId())
                .getResultList()
                .chain(rows -> {
                    if (rows.size() > 1) throw new IllegalStateException("Multiple current document revisions");
                    return session.find(ResourceItemDataValue.class, rows.isEmpty() ? getId() : rows.getFirst())
                            .map(value -> unzip(value == null ? new byte[0] : value.getData()));
                });
    }

    @Override
    public Uni<String> getFilename(Mutiny.StatelessSession session) {
        ResourceItemData rid = new ResourceItemData();
        return rid.builder(session)
                .inActiveRange()
                .inDateRange()
                .where(ResourceItemData_.resource, Equals, this)
                .get()
                .onItem()
                .ifNotNull()
                .transform(r -> "data/" + r.getId() + ".dat")
                .onItem()
                .ifNull()
                .continueWith(() -> null);
    }

    @Override
    public Uni<IResourceData<?, ?, ?>> getDataRow(Mutiny.StatelessSession session, UUID... identityToken) {
        ResourceItemData rid = new ResourceItemData();
        return rid.builder(session)
                .inActiveRange()
                .inDateRange()
                .where(ResourceItemData_.resource, Equals, this)
                .get()
                .map(ridd -> ridd);
    }

    /**
     * GZip to ensure that the compressed file is always the same given the same input,
     * zips change headers
     *
     * @param data
     * @return
     */
    byte[] zip(byte[] data) {
        return data;
    }

    /**
     * UnGZIP - maybe add a tarball for password?
     *
     * @param data
     * @return
     */
    byte[] unzip(byte[] data) {
        if (data == null) {
            data = new byte[0];
        }
        byte[] outcome = data;
        return outcome;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        ResourceItem that = (ResourceItem) o;
        return Objects.equals(getId(), that.getId());
    }

    @Override
    public int hashCode() {
        return Objects.hash(getId());
    }

    @Override
    public String toString() {
        return getId() + "";
    }

    /**
     * Archives the entity by setting its active flag to archived.
     * This method is reactive as it performs a database operation.
     *
     * @return A Uni that completes when the archiving is done
     */
    @SuppressWarnings("unchecked")
    public Uni<ResourceItem> archive(Mutiny.StatelessSession session) {
        IEnterprise<?, ?> enterprise = getEnterpriseID();
        ActiveFlagSystem activeSystem = com.guicedee.client.IGuiceContext.get(ActiveFlagSystem.class);
        return activeSystem.getSystemToken(session, enterprise).chain(systemToken -> {
            return com.guicedee.client.IGuiceContext.get(IActiveFlagService.class)
                    .getArchivedFlag(session, enterprise, systemToken)
                    .chain(archivedFlag -> {
                        setActiveFlagID((IActiveFlag<?, ?>) archivedFlag);
                        return session.update(this).replaceWith(this);
                    });
        });
    }

    @Override
    public Uni<String> getResourceItemDataType() {
        return Uni.createFrom().item(this.resourceItemDataType);
    }

    public ResourceItem setResourceItemDataType(@Size(max = 150) String resourceItemDataType) {
        this.resourceItemDataType = resourceItemDataType;
        return this;
    }

    @Override
    public void configureNewHierarchyItem(
            IWarehouseRelationshipClassificationTable<?, ?, ResourceItem, ResourceItem, UUID, ?> newLink,
            ResourceItem parent,
            ResourceItem child,
            String value) {
        ResourceItemXResourceItem ri = (ResourceItemXResourceItem) newLink;
        ri.setParentResourceItemID(parent);
        ri.setChildResourceItemID(child);
        ri.setValue(value);
    }

    @Override
    public io.smallrye.mutiny.Uni<Void> configureForClassification(
            Mutiny.StatelessSession session,
            IWarehouseRelationshipClassificationTable linkTable,
            IClassification<?, ?> classificationValue,
            ISystems<?, ?> system) {
        ResourceItemXClassification rxc = (ResourceItemXClassification) linkTable;
        rxc.setResourceItemID(this);
        return io.smallrye.mutiny.Uni.createFrom().voidItem();
    }

    @Override
    public void configureResourceItemTypeLinkValue(
            IWarehouseRelationshipTable linkTable,
            ResourceItem primary,
            IResourceItemType<?, ?> secondary,
            IClassification<?, ?> classificationValue,
            String value,
            IEnterprise<?, ?> enterprise) {
        ResourceItemXResourceItemType rix = (ResourceItemXResourceItemType) linkTable;
        rix.setResourceItemID(primary);
        rix.setResourceItemTypeID((ResourceItemType) secondary);
        rix.setClassificationID(classificationValue);
        rix.setValue(value);
    }

    // ───────────────────────────────────────────────────────────────────────────
    // Fluent JSON document API — store fields/children of a JSON resource item in MongoDB
    // ───────────────────────────────────────────────────────────────────────────

    private com.guicedee.activitymaster.fsdm.ResourceItemJsonStore jsonStore() {
        return IGuiceContext.get(com.guicedee.activitymaster.fsdm.ResourceItemJsonStore.class);
    }

    @Override
    public Uni<Void> storeField(String fieldPath, Object value) {
        return jsonStore().setField(getId(), fieldPath, value);
    }

    @Override
    public Uni<Void> storeFields(java.util.Map<String, ?> fields) {
        return jsonStore().setFields(getId(), fields);
    }

    @Override
    public Uni<Void> removeField(String fieldPath) {
        return jsonStore().unsetField(getId(), fieldPath);
    }

    @Override
    public Uni<Void> addJsonChild(String arrayPath, Object child) {
        return jsonStore().pushChild(getId(), arrayPath, child);
    }

    @Override
    public Uni<Void> removeJsonChild(String arrayPath, Object match) {
        return jsonStore().pullChild(getId(), arrayPath, match);
    }

    @Override
    public Uni<io.vertx.core.json.JsonObject> getJson() {
        return jsonStore().fetchJson(getId());
    }
}
