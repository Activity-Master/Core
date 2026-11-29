package com.guicedee.activitymaster.fsdm.db.entities.classifications.builders;

import com.guicedee.activitymaster.fsdm.db.abstraction.WarehouseClassificationRelationshipTable;
import com.guicedee.activitymaster.fsdm.db.abstraction.builders.QueryBuilderRelationshipClassification;
import com.guicedee.activitymaster.fsdm.db.entities.classifications.*;
import jakarta.persistence.metamodel.SingularAttribute;

import java.util.UUID;

public class ClassificationDataConceptXClassificationQueryBuilder
        extends QueryBuilderRelationshipClassification<
                ClassificationDataConcept,
                Classification,
                ClassificationDataConceptXClassificationQueryBuilder,
                ClassificationDataConceptXClassification,
                UUID,
                ClassificationDataConceptXClassificationSecurityTokenQueryBuilder> {
    @Override
    public SingularAttribute<ClassificationDataConceptXClassification, ClassificationDataConcept>
            getPrimaryAttribute() {
        return ClassificationDataConceptXClassification_.classificationDataConceptID;
    }

    @Override
    public SingularAttribute<WarehouseClassificationRelationshipTable, Classification> getSecondaryAttribute() {
        return ClassificationDataConceptXClassification_.classificationID;
    }
}
