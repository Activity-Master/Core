package com.guicedee.activitymaster.fsdm.db.entities.rules.builders;

import com.guicedee.activitymaster.fsdm.db.abstraction.builders.QueryBuilderRelationshipClassification;
import com.guicedee.activitymaster.fsdm.db.entities.rules.*;
import jakarta.persistence.metamodel.SingularAttribute;

import java.util.UUID;

public class RulesXRulesQueryBuilder
        extends QueryBuilderRelationshipClassification<
                Rules, Rules, RulesXRulesQueryBuilder, RulesXRules, UUID, RulesXRulesSecurityTokenQueryBuilder> {
    @Override
    public SingularAttribute<RulesXRules, Rules> getPrimaryAttribute() {
        return RulesXRules_.parentRulesID;
    }

    @Override
    public SingularAttribute<RulesXRules, Rules> getSecondaryAttribute() {
        return RulesXRules_.childRulesID;
    }
}
