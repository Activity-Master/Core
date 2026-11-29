package com.guicedee.activitymaster.fsdm.db.entities.time.builders;

import com.guicedee.activitymaster.fsdm.db.abstraction.builders.DefaultTimeQueryBuilder;
import com.guicedee.activitymaster.fsdm.db.entities.time.PublicHolidays;

public class PublicHolidaysQueryBuilder
        extends DefaultTimeQueryBuilder<PublicHolidaysQueryBuilder, PublicHolidays, Integer> {
    @Override
    public boolean isIdGenerated() {
        return true;
    }
}
