package com.guicedee.activitymaster.fsdm.db.entities.involvedparty.builders;

import com.entityassist.querybuilder.builders.JoinExpression;
import com.google.inject.Inject;
import com.guicedee.activitymaster.fsdm.client.services.IInvolvedPartyService;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.classifications.IClassification;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.party.IInvolvedPartyQueryBuilder;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.systems.ISystems;
import com.guicedee.activitymaster.fsdm.db.abstraction.builders.QueryBuilderSCD;
import com.guicedee.activitymaster.fsdm.db.entities.involvedparty.*;
import jakarta.persistence.criteria.JoinType;

import java.util.UUID;

import static com.entityassist.enumerations.Operand.*;

public class InvolvedPartyQueryBuilder
        extends QueryBuilderSCD<InvolvedPartyQueryBuilder, InvolvedParty, UUID, InvolvedPartySecurityTokenQueryBuilder>
        implements IInvolvedPartyQueryBuilder<InvolvedPartyQueryBuilder, InvolvedParty> {
    @Inject
    private IInvolvedPartyService<?> involvedPartyService;

    @Override
    public InvolvedPartyQueryBuilder findByIdentificationType(
            String idType, String value, ISystems<?, ?> system, java.util.UUID... identityTokens) {
        InvolvedPartyXInvolvedPartyIdentificationTypeQueryBuilder joinTableQueryBuilder = isStateless()
                ? new InvolvedPartyXInvolvedPartyIdentificationType().builder(getEntityManagerStateless())
                : new InvolvedPartyXInvolvedPartyIdentificationType().builder(getEntityManager());

        // Bind to the final criteria join before creating predicates. Deferred builder
        // joins reset the child root and discard direct type/encrypted-value filters.
        JoinExpression<?, ?, ?> identityJoin = new JoinExpression<>();
        join(InvolvedParty_.identities, JoinType.INNER, identityJoin);
        joinTableQueryBuilder.reset(identityJoin.getGeneratedRoot());
        joinTableQueryBuilder.withEnterprise(system.getEnterprise()).withType(idType, system, identityTokens);

        if (value != null) {
            joinTableQueryBuilder.withValue(value);
        }
        joinTableQueryBuilder.inDateRange();
        joinTableQueryBuilder.inActiveRange();

        getFilters().addAll(joinTableQueryBuilder.getFilters());

        inActiveRange();
        inDateRange();

        return this;
    }

    @Override
    public InvolvedPartyQueryBuilder findByType(
            String idType, String value, ISystems<?, ?> system, java.util.UUID... identityTokens) {
        InvolvedPartyXInvolvedPartyTypeQueryBuilder joinTableQueryBuilder = isStateless()
                ? new InvolvedPartyXInvolvedPartyType().builder(getEntityManagerStateless())
                : new InvolvedPartyXInvolvedPartyType().builder(getEntityManager());

        JoinExpression<?, ?, ?> xJoin = new JoinExpression<>();
        var idTypeJoin =
                joinTableQueryBuilder.join(InvolvedPartyXInvolvedPartyType_.involvedPartyTypeID, JoinType.INNER, xJoin);
        idTypeJoin.getFilters().add(xJoin.getFilter("name", Equals, idType));

        if (value != null) {
            joinTableQueryBuilder.withValue(value);
        }
        joinTableQueryBuilder.inDateRange();
        joinTableQueryBuilder.inActiveRange();

        join(InvolvedParty_.types, joinTableQueryBuilder, JoinType.INNER);

        inActiveRange();
        inDateRange();
        return this;
    }

    @Override
    public InvolvedPartyQueryBuilder findByTypeAll(
            String idType, String value, ISystems<?, ?> system, java.util.UUID... identityTokens) {
        InvolvedPartyXInvolvedPartyTypeQueryBuilder joinTableQueryBuilder = isStateless()
                ? new InvolvedPartyXInvolvedPartyType().builder(getEntityManagerStateless())
                : new InvolvedPartyXInvolvedPartyType().builder(getEntityManager());

        JoinExpression<?, ?, ?> xJoin = new JoinExpression<>();
        var idTypeJoin =
                joinTableQueryBuilder.join(InvolvedPartyXInvolvedPartyType_.involvedPartyTypeID, JoinType.INNER, xJoin);
        idTypeJoin.getFilters().add(xJoin.getFilter("name", Equals, idType));

        if (value != null) {
            joinTableQueryBuilder.withValue(value);
        }
        join(InvolvedParty_.types, joinTableQueryBuilder, JoinType.INNER);
        return this;
    }

    @Override
    public InvolvedPartyQueryBuilder withClassification(
            IClassification<?, ?> classification, String value, ISystems<?, ?> system) {
        JoinExpression joinExpression = new JoinExpression();
        InvolvedPartyXClassificationQueryBuilder builder = isStateless()
                ? new InvolvedPartyXClassification()
                        .builder(getEntityManagerStateless())
                        .inActiveRange()
                        .inDateRange()
                        .withValue(value)
                        .withClassification(classification.getName(), system)
                : new InvolvedPartyXClassification()
                        .builder(getEntityManager())
                        .inActiveRange()
                        .inDateRange()
                        .withValue(value)
                        .withClassification(classification.getName(), system);

        join(InvolvedParty_.classifications, builder, JoinType.INNER, joinExpression);
        return this;
    }
}
