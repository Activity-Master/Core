package com.guicedee.activitymaster.fsdm.db.entities.product.builders;

import com.guicedee.activitymaster.fsdm.db.abstraction.WarehouseClassificationRelationshipTable;
import com.guicedee.activitymaster.fsdm.db.abstraction.builders.QueryBuilderRelationshipClassification;
import com.guicedee.activitymaster.fsdm.db.entities.classifications.Classification;
import com.guicedee.activitymaster.fsdm.db.entities.product.*;
import jakarta.persistence.metamodel.SingularAttribute;

import java.util.UUID;

public class ProductTypeXClassificationQueryBuilder
        extends QueryBuilderRelationshipClassification<
                ProductType,
                Classification,
                ProductTypeXClassificationQueryBuilder,
                ProductTypeXClassification,
                UUID,
                ProductTypeXClassificationSecurityTokenQueryBuilder> {
    @Override
    public SingularAttribute<ProductTypeXClassification, ProductType> getPrimaryAttribute() {
        return ProductTypeXClassification_.productTypeID;
    }

    @Override
    public SingularAttribute<WarehouseClassificationRelationshipTable, Classification> getSecondaryAttribute() {
        return ProductTypeXClassification_.classificationID;
    }
}
