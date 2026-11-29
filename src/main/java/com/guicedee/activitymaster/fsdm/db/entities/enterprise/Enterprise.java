package com.guicedee.activitymaster.fsdm.db.entities.enterprise;

import com.fasterxml.jackson.annotation.*;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.IWarehouseRelationshipClassificationTable;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.classifications.IClassification;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.systems.ISystems;
import com.guicedee.activitymaster.fsdm.db.abstraction.WarehouseCoreTable;
import com.guicedee.activitymaster.fsdm.db.entities.activeflag.ActiveFlag;
import com.guicedee.activitymaster.fsdm.db.entities.enterprise.builders.EnterpriseQueryBuilder;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import jakarta.xml.bind.annotation.XmlRootElement;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.reactive.mutiny.Mutiny;

import java.io.Serial;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility.*;

/**
 * @author Marc Magon
 * @version 1.0
 * @since 07 Dec 2016
 */
@SuppressWarnings("unused")
@Entity
@Table(name = "Enterprise", schema = "dbo")
@XmlRootElement
@Cacheable
@org.hibernate.annotations.Cache(usage = CacheConcurrencyStrategy.NONSTRICT_READ_WRITE)
@Access(AccessType.FIELD)
@JsonInclude(JsonInclude.Include.NON_EMPTY)
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonAutoDetect(fieldVisibility = ANY, getterVisibility = NONE, setterVisibility = NONE)
@JsonIdentityInfo(generator = ObjectIdGenerators.PropertyGenerator.class, property = "id")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class Enterprise extends WarehouseCoreTable<Enterprise, EnterpriseQueryBuilder, UUID, EnterpriseSecurityToken>
        implements IEnterprise<Enterprise, EnterpriseQueryBuilder> {
    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @Column(nullable = false, name = "EnterpriseID")
    @JsonValue
    //
    private java.util.UUID id;

    @Basic(optional = false, fetch = FetchType.EAGER)
    @NotNull
    @Column(nullable = false, name = "EnterpriseName")
    private String name;

    @Basic(optional = false, fetch = FetchType.EAGER)
    @NotNull
    @Column(nullable = false, name = "EnterpriseDesc")
    private String description;

    @OneToMany(
            mappedBy = "enterpriseID",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private List<ActiveFlag> activeFlags;

    @OneToMany(
            mappedBy = "enterpriseID",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private List<EnterpriseSecurityToken> securities;

    @OneToMany(
            mappedBy = "enterpriseID",
            fetch = FetchType.LAZY,
            cascade = {CascadeType.ALL})
    private List<EnterpriseXClassification> classifications;

    public Enterprise(UUID id, String enterpriseName, String enterpriseDesc) {
        this.id = id;
        name = enterpriseName;
        description = enterpriseDesc;
    }

    @Override
    public String toString() {
        return getName();
    }

    @Override
    public void configureSecurityEntity(EnterpriseSecurityToken securityEntity) {
        securityEntity.setBase(this);
    }

    // @Override
    public void configureForClassification(EnterpriseXClassification classificationLink, ISystems<?, ?> system) {
        classificationLink.setEnterpriseID(this);
    }

    @Override
    public @NotNull String getName() {
        return name;
    }

    @Override
    public Enterprise setName(@NotNull String name) {
        this.name = name;
        return this;
    }

    @Override
    public @NotNull String getDescription() {
        return description;
    }

    @Override
    public Enterprise setDescription(@NotNull String description) {
        this.description = description;
        return this;
    }

    public String name() {
        return getName();
    }

    public String classificationDescription() {
        return getDescription();
    }

    @Override
    public io.smallrye.mutiny.Uni<Void> configureForClassification(
            Mutiny.StatelessSession session,
            IWarehouseRelationshipClassificationTable linkTable,
            IClassification<?, ?> classificationValue,
            ISystems<?, ?> system) {
        ((EnterpriseXClassification) linkTable).setEnterpriseID(this);
        return io.smallrye.mutiny.Uni.createFrom().voidItem();
    }

    @Override
    public @NotNull boolean isFake() {
        return getId() == null;
    }

    public List<EnterpriseSecurityToken> getSecurities() {
        return securities;
    }

    public Enterprise setSecurities(List<EnterpriseSecurityToken> securities) {
        this.securities = securities;
        return this;
    }

    public List<EnterpriseXClassification> getClassifications() {
        return classifications;
    }

    public Enterprise setClassifications(List<EnterpriseXClassification> classifications) {
        this.classifications = classifications;
        return this;
    }

    public List<ActiveFlag> getActiveFlags() {
        return activeFlags;
    }

    public Enterprise setActiveFlags(List<ActiveFlag> activeFlags) {
        this.activeFlags = activeFlags;
        return this;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        Enterprise that = (Enterprise) o;
        return Objects.equals(getName(), that.getName());
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(getName());
    }
}
