package com.guicedee.activitymaster.fsdm.db.entities.address;

import com.guicedee.activitymaster.fsdm.db.abstraction.WarehouseSecurityTable;
import com.guicedee.activitymaster.fsdm.db.entities.address.builders.AddressSecurityTokenQueryBuilder;
import jakarta.persistence.*;
import jakarta.xml.bind.annotation.XmlRootElement;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serial;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/**
 * @author Marc Magon
 * @version 1.0
 * @since 07 Dec 2016
 */
@Entity
@Table(schema = "Address", name = "AddressSecurityToken")
@XmlRootElement
@Access(AccessType.FIELD)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class AddressSecurityToken
        extends WarehouseSecurityTable<AddressSecurityToken, AddressSecurityTokenQueryBuilder, UUID>
        implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @Column(nullable = false, name = "AddressSecurityTokenID")
    private java.util.UUID id;

    @JoinColumn(name = "AddressID", referencedColumnName = "AddressID", nullable = false)
    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    private Address base;

    public String toString() {
        return "AddressSecurityToken(id=" + this.getId() + ", base=" + this.getBase() + ")";
    }

    public AddressSecurityToken setBase(Address base) {
        this.base = base;
        return this;
    }

    public Address getBase() {
        return base;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        AddressSecurityToken that = (AddressSecurityToken) o;
        return Objects.equals(getId(), that.getId());
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(getId());
    }
}
