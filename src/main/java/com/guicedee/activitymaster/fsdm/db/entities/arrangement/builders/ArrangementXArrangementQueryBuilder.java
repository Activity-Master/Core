package com.guicedee.activitymaster.fsdm.db.entities.arrangement.builders;

import com.guicedee.activitymaster.fsdm.db.abstraction.builders.QueryBuilderRelationshipClassification;
import com.guicedee.activitymaster.fsdm.db.entities.arrangement.*;
import jakarta.persistence.metamodel.SingularAttribute;

import java.util.UUID;

public class ArrangementXArrangementQueryBuilder
        extends QueryBuilderRelationshipClassification<
                Arrangement,
                Arrangement,
                ArrangementXArrangementQueryBuilder,
                ArrangementXArrangement,
                UUID,
                ArrangementXArrangementSecurityTokenQueryBuilder> {
    @Override
    public SingularAttribute<ArrangementXArrangement, Arrangement> getPrimaryAttribute() {
        return ArrangementXArrangement_.parentArrangementID;
    }

    @Override
    public SingularAttribute<ArrangementXArrangement, Arrangement> getSecondaryAttribute() {
        return ArrangementXArrangement_.childArrangementID;
    }
}
