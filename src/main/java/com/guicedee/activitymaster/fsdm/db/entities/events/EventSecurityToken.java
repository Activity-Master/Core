package com.guicedee.activitymaster.fsdm.db.entities.events;

import com.guicedee.activitymaster.fsdm.db.abstraction.WarehouseSecurityTable;
import com.guicedee.activitymaster.fsdm.db.entities.events.builders.EventSecurityTokenQueryBuilder;
import jakarta.persistence.*;
import jakarta.xml.bind.annotation.XmlRootElement;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serial;
import java.util.Objects;
import java.util.UUID;

/**
 * @author Marc Magon
 * @version 1.0
 * @since 07 Dec 2016
 */
@Entity
@Table(schema = "Event", name = "EventSecurityToken")
@XmlRootElement
@Access(AccessType.FIELD)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class EventSecurityToken
        extends WarehouseSecurityTable<EventSecurityToken, EventSecurityTokenQueryBuilder, UUID> {

    @Serial
    private static final long serialVersionUID = 1L;

    @Id
    @Column(nullable = false, name = "EventsSecurityTokenID")
    private java.util.UUID id;

    @JoinColumn(name = "EventsID", referencedColumnName = "EventID", nullable = false)
    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    private Event base;

    public String toString() {
        return "EventSecurityToken(id=" + this.getId() + ", base=" + this.getBase() + ")";
    }

    public EventSecurityToken setBase(Event base) {
        this.base = base;
        return this;
    }

    public Event getBase() {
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
        EventSecurityToken that = (EventSecurityToken) o;
        return Objects.equals(getId(), that.getId());
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(getId());
    }
}
