package com.guicedee.activitymaster.fsdm.db.entities.events.builders;

import com.guicedee.activitymaster.fsdm.db.abstraction.builders.QueryBuilderRelationshipClassification;
import com.guicedee.activitymaster.fsdm.db.entities.classifications.Classification;
import com.guicedee.activitymaster.fsdm.db.entities.events.*;
import jakarta.persistence.metamodel.SingularAttribute;

import java.util.UUID;

public class EventXClassificationQueryBuilder
        extends QueryBuilderRelationshipClassification<
                Event,
                Classification,
                EventXClassificationQueryBuilder,
                EventXClassification,
                UUID,
                EventXClassificationSecurityTokenQueryBuilder> {
    @Override
    public SingularAttribute<EventXClassification, Event> getPrimaryAttribute() {
        return EventXClassification_.eventID;
    }

    @Override
    public SingularAttribute<EventXClassification, Classification> getSecondaryAttribute() {
        return (SingularAttribute) getAttribute("classificationID");
    }
}
