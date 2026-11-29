package com.guicedee.activitymaster.fsdm.db.entities.involvedparty.builders;

import com.guicedee.activitymaster.fsdm.client.services.builders.IQueryBuilderNamesAndDescriptions;
import com.guicedee.activitymaster.fsdm.db.abstraction.builders.QueryBuilderSCD;
import com.guicedee.activitymaster.fsdm.db.entities.involvedparty.InvolvedPartyOrganicType;

import java.util.UUID;

public class InvolvedPartyOrganicTypeQueryBuilder
        extends QueryBuilderSCD<
                InvolvedPartyOrganicTypeQueryBuilder,
                InvolvedPartyOrganicType,
                UUID,
                InvolvedPartyOrganicTypeSecurityTokenQueryBuilder>
        implements IQueryBuilderNamesAndDescriptions<
                InvolvedPartyOrganicTypeQueryBuilder, InvolvedPartyOrganicType, UUID> {}
