package com.guicedee.activitymaster.fsdm.db.entities.events.builders;

import com.guicedee.activitymaster.fsdm.db.abstraction.builders.QueryBuilderSecurities;
import com.guicedee.activitymaster.fsdm.db.entities.events.EventXEventTypeSecurityToken;
import com.guicedee.activitymaster.fsdm.db.entities.events.EventXEventTypeSecurityToken_;
import jakarta.persistence.metamodel.Attribute;

import java.util.UUID;

public class EventXEventTypeSecurityTokenQueryBuilder
        extends QueryBuilderSecurities<EventXEventTypeSecurityTokenQueryBuilder, EventXEventTypeSecurityToken, UUID> {
    @Override
    protected Attribute getMyAttribute() {
        return EventXEventTypeSecurityToken_.base;
    }
}
