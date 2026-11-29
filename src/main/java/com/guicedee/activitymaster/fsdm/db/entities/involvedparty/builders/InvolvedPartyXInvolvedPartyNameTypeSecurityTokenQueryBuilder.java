package com.guicedee.activitymaster.fsdm.db.entities.involvedparty.builders;

import com.guicedee.activitymaster.fsdm.db.abstraction.builders.QueryBuilderSecurities;
import com.guicedee.activitymaster.fsdm.db.entities.involvedparty.InvolvedPartyXInvolvedPartyNameTypeSecurityToken;
import com.guicedee.activitymaster.fsdm.db.entities.involvedparty.InvolvedPartyXInvolvedPartyNameTypeSecurityToken_;
import jakarta.persistence.metamodel.Attribute;

import java.util.UUID;

public class InvolvedPartyXInvolvedPartyNameTypeSecurityTokenQueryBuilder
        extends QueryBuilderSecurities<
                InvolvedPartyXInvolvedPartyNameTypeSecurityTokenQueryBuilder,
                InvolvedPartyXInvolvedPartyNameTypeSecurityToken,
                UUID> {
    @Override
    protected Attribute getMyAttribute() {
        return InvolvedPartyXInvolvedPartyNameTypeSecurityToken_.base;
    }
}
