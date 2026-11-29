package com.guicedee.activitymaster.fsdm.db.entities.classifications.builders;

import com.guicedee.activitymaster.fsdm.db.abstraction.builders.QueryBuilderSecurities;
import com.guicedee.activitymaster.fsdm.db.entities.classifications.ClassificationDataConceptSecurityToken;
import com.guicedee.activitymaster.fsdm.db.entities.classifications.ClassificationDataConceptSecurityToken_;
import jakarta.persistence.metamodel.Attribute;

import java.util.UUID;

public class ClassificationDataConceptSecurityTokenQueryBuilder
        extends QueryBuilderSecurities<
                ClassificationDataConceptSecurityTokenQueryBuilder, ClassificationDataConceptSecurityToken, UUID> {
    @Override
    protected Attribute getMyAttribute() {
        return ClassificationDataConceptSecurityToken_.base;
    }
}
