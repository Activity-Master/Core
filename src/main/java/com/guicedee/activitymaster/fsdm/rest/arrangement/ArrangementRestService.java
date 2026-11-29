package com.guicedee.activitymaster.fsdm.rest.arrangement;

import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

import com.entityassist.services.entities.IRootEntity;
import com.google.inject.Inject;
import com.guicedee.activitymaster.fsdm.ArrangementsService;
import com.guicedee.activitymaster.fsdm.client.services.IArrangementsService;
import com.guicedee.activitymaster.fsdm.client.services.IClassificationService;
import com.guicedee.activitymaster.fsdm.client.services.IInvolvedPartyService;
import com.guicedee.activitymaster.fsdm.client.services.IResourceItemService;
import com.guicedee.activitymaster.fsdm.client.services.SessionUtils;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.arrangements.IArrangement;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.systems.ISystems;
import com.guicedee.activitymaster.fsdm.client.services.rest.arrangements.*;
import com.guicedee.activitymaster.fsdm.db.abstraction.WarehouseBaseTable;
import com.guicedee.activitymaster.fsdm.db.entities.arrangement.*;
import com.guicedee.activitymaster.fsdm.db.entities.events.EventXArrangement;
import com.guicedee.activitymaster.fsdm.db.entities.events.EventXArrangement_;

import com.guicedee.activitymaster.fsdm.client.services.rest.EntityRef;
import com.guicedee.activitymaster.fsdm.client.services.rest.PivotEntry;
import com.guicedee.activitymaster.fsdm.client.services.rest.RelationshipUpdateEntry;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.tuples.Tuple4;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.persistence.NoResultException;
import jakarta.ws.rs.*;
import lombok.extern.log4j.Log4j2;
import org.hibernate.reactive.mutiny.Mutiny;

import static com.entityassist.enumerations.Operand.Equals;

@Path("{enterprise}/arrangement")
@Tag(name = "Arrangements", description = "Resource arrangements and bookings, including the optimised pivot read.")
@Log4j2
public class ArrangementRestService {

    @Inject
    private IArrangementsService<ArrangementsService> arrangementsService;

    @Inject
    private IResourceItemService<?> resourceItemService;

    @Inject
    private IInvolvedPartyService<?> involvedPartyService;

    @Inject
    private IClassificationService<?> classificationService;

    @Inject
    private com.guicedee.activitymaster.fsdm.rest.EventActionSupport eventActionSupport;

    @POST
    @Path("{requestingSystemName}/find")
    @Operation(
            summary = "Find an arrangement",
            description =
                    "Returns an arrangement by id, hydrating only the relationship categories named in the request's includes list.")
    @ApiResponse(responseCode = "200", description = "Arrangement found (null body if no result)")
    @ApiResponse(responseCode = "500", description = "Lookup failure")
    public Uni<ArrangementDTO> find(
            @Parameter(description = "Owning enterprise name") @PathParam("enterprise") String enterpriseName,
            @Parameter(description = "Requesting system name (security scope)") @PathParam("requestingSystemName")
                    String requestingSystemName,
            ArrangementFindDTO findDto) {
        UUID arrangementId = findDto.arrangementId;
        List<ArrangementDataIncludes> includesList = findDto.includes;
        return SessionUtils.<ArrangementDTO>withActivityMasterStateless(
                enterpriseName,
                requestingSystemName,
                (Tuple4<Mutiny.StatelessSession, IEnterprise<?, ?>, ISystems<?, ?>, UUID[]> tuple) -> {
                    Mutiny.StatelessSession session = tuple.getItem1();
                    ISystems<?, ?> system = tuple.getItem3();
                    UUID[] token = tuple.getItem4();
                    return arrangementsService
                            .find(session, arrangementId, system, token)
                            .chain(arrangement -> {
                                ArrangementDTO dto = new ArrangementDTO();
                                dto.arrangementId = arrangementId;
                                Arrangement arr = (Arrangement) arrangement;

                                // Build the chain of queries sequentially based on requested includes
                                Uni<ArrangementDTO> chain = Uni.createFrom().item(dto);

                                if (includesList == null || includesList.isEmpty()) {
                                    return chain;
                                }

                                for (ArrangementDataIncludes include : includesList) {
                                    chain = chain.chain(d -> fetchInclude(session, arr, d, include, system, token));
                                }

                                return chain;
                            })
                            .onFailure(NoResultException.class)
                            .recoverWithItem(() -> null)
                            .onFailure()
                            .invoke(e -> log.error(
                                    "Error finding arrangement with ID {} for enterprise {} and system {}",
                                    arrangementId,
                                    enterpriseName,
                                    requestingSystemName,
                                    e));
                });
    }

    /**
     * Fetches a single include for the given arrangement and populates the DTO.
     * Each include queries its respective relationship table, pivoting the results into a Map.
     */
    private Uni<ArrangementDTO> fetchInclude(
            Mutiny.StatelessSession session,
            Arrangement arrangement,
            ArrangementDTO dto,
            ArrangementDataIncludes include,
            ISystems<?, ?> system,
            UUID[] token) {
        return switch (include) {
            case Types ->
                new ArrangementXArrangementType()
                        .builder(session)
                        .where(ArrangementXArrangementType_.arrangement, Equals, arrangement)
                        .inActiveRange()
                        .inDateRange()
                        .getAll()
                        .chain(list -> {
                            Map<String, String> map = new LinkedHashMap<>();
                            Uni<Void> fetchChain = Uni.createFrom().voidItem();
                            for (ArrangementXArrangementType link : list) {
                                fetchChain = fetchChain.chain(() -> session.fetch(link.getType())
                                        .invoke(type -> {
                                            String key = type != null && type.getName() != null
                                                    ? type.getName()
                                                    : String.valueOf(link.getId());
                                            map.put(key, link.getValue());
                                        })
                                        .replaceWithVoid());
                            }
                            return fetchChain.replaceWith(() -> {
                                dto.types = map;
                                return dto;
                            });
                        });

            case Classifications ->
                new ArrangementXClassification()
                        .builder(session)
                        .where(ArrangementXClassification_.arrangementID, Equals, arrangement)
                        .inActiveRange()
                        .inDateRange()
                        .getAll()
                        .chain(list -> {
                            Map<String, String> map = new LinkedHashMap<>();
                            Uni<Void> fetchChain = Uni.createFrom().voidItem();
                            for (ArrangementXClassification link : list) {
                                fetchChain = fetchChain.chain(() -> classificationService
                                        .find(
                                                session,
                                                link.getClassificationID().getId(),
                                                system,
                                                token)
                                        .invoke(classification -> {
                                            String key = classification != null && classification.getName() != null
                                                    ? classification.getName()
                                                    : String.valueOf(link.getId());
                                            map.put(key, link.getValue());
                                        })
                                        .replaceWithVoid());
                            }
                            return fetchChain.replaceWith(() -> {
                                dto.classifications = map;
                                return dto;
                            });
                        });

            case Parties ->
                new ArrangementXInvolvedParty()
                        .builder(session)
                        .where(ArrangementXInvolvedParty_.arrangementID, Equals, arrangement)
                        .inActiveRange()
                        .inDateRange()
                        .getAll()
                        .chain(list -> {
                            Map<String, String> map = new LinkedHashMap<>();
                            Uni<Void> fetchChain = Uni.createFrom().voidItem();
                            for (ArrangementXInvolvedParty link : list) {
                                fetchChain = fetchChain.chain(() -> session.fetch(link.getInvolvedPartyID())
                                        .invoke(ip -> {
                                            String key = ip != null && ip.getId() != null
                                                    ? ip.getId().toString()
                                                    : String.valueOf(link.getId());
                                            map.put(key, link.getValue());
                                        })
                                        .replaceWithVoid());
                            }
                            return fetchChain.replaceWith(() -> {
                                dto.parties = map;
                                return dto;
                            });
                        });

            case Resources ->
                new ArrangementXResourceItem()
                        .builder(session)
                        .where(ArrangementXResourceItem_.arrangementID, Equals, arrangement)
                        .inActiveRange()
                        .inDateRange()
                        .getAll()
                        .chain(list -> {
                            Map<String, String> map = new LinkedHashMap<>();
                            Uni<Void> fetchChain = Uni.createFrom().voidItem();
                            for (ArrangementXResourceItem link : list) {
                                fetchChain = fetchChain.chain(() -> classificationService
                                        .find(
                                                session,
                                                link.getClassificationID().getId(),
                                                system,
                                                token)
                                        .chain(classification -> session.fetch(link.getResourceItemID())
                                                .invoke(resource -> {
                                                    String key =
                                                            classification != null && classification.getName() != null
                                                                    ? classification.getName()
                                                                    : String.valueOf(link.getId());
                                                    String value = resource != null && resource.getId() != null
                                                            ? resource.getId().toString()
                                                            : link.getValue();
                                                    map.put(key, value);
                                                }))
                                        .replaceWithVoid());
                            }
                            return fetchChain.replaceWith(() -> {
                                dto.resources = map;
                                return dto;
                            });
                        });

            case Events ->
                new EventXArrangement()
                        .builder(session)
                        .where(EventXArrangement_.arrangementID, Equals, arrangement)
                        .inActiveRange()
                        .inDateRange()
                        .getAll()
                        .chain(list -> {
                            Map<String, String> map = new LinkedHashMap<>();
                            Uni<Void> fetchChain = Uni.createFrom().voidItem();
                            for (EventXArrangement link : list) {
                                fetchChain = fetchChain.chain(() -> session.fetch(link.getEventID())
                                        .invoke(event -> {
                                            String key = event != null && event.getId() != null
                                                    ? event.getId().toString()
                                                    : String.valueOf(link.getId());
                                            map.put(key, link.getValue());
                                        })
                                        .replaceWithVoid());
                            }
                            return fetchChain.replaceWith(() -> {
                                dto.events = map;
                                return dto;
                            });
                        });

            case Rules ->
                new ArrangementXRules()
                        .builder(session)
                        .where(ArrangementXRules_.arrangement, Equals, arrangement)
                        .inActiveRange()
                        .inDateRange()
                        .getAll()
                        .chain(list -> {
                            Map<String, String> map = new LinkedHashMap<>();
                            Uni<Void> fetchChain = Uni.createFrom().voidItem();
                            for (ArrangementXRules link : list) {
                                fetchChain = fetchChain.chain(() -> session.fetch(link.getRulesID())
                                        .invoke(rules -> {
                                            String key = rules != null && rules.getId() != null
                                                    ? rules.getId().toString()
                                                    : String.valueOf(link.getId());
                                            map.put(key, link.getValue());
                                        })
                                        .replaceWithVoid());
                            }
                            return fetchChain.replaceWith(() -> {
                                dto.rules = map;
                                return dto;
                            });
                        });

            case Products ->
                new ArrangementXProduct()
                        .builder(session)
                        .where(ArrangementXProduct_.arrangementID, Equals, arrangement)
                        .inActiveRange()
                        .inDateRange()
                        .getAll()
                        .chain(list -> {
                            Map<String, String> map = new LinkedHashMap<>();
                            Uni<Void> fetchChain = Uni.createFrom().voidItem();
                            for (ArrangementXProduct link : list) {
                                fetchChain = fetchChain.chain(() -> session.fetch(link.getProductID())
                                        .invoke(product -> {
                                            String key = product != null && product.getId() != null
                                                    ? product.getId().toString()
                                                    : String.valueOf(link.getId());
                                            map.put(key, link.getValue());
                                        })
                                        .replaceWithVoid());
                            }
                            return fetchChain.replaceWith(() -> {
                                dto.products = map;
                                return dto;
                            });
                        });

            case RuleTypes ->
                new ArrangementXRulesType()
                        .builder(session)
                        .where(ArrangementXRulesType_.arrangement, Equals, arrangement)
                        .inActiveRange()
                        .inDateRange()
                        .getAll()
                        .chain(list -> {
                            Map<String, String> map = new LinkedHashMap<>();
                            Uni<Void> fetchChain = Uni.createFrom().voidItem();
                            for (ArrangementXRulesType link : list) {
                                fetchChain = fetchChain.chain(() -> session.fetch(link.getRulesTypeID())
                                        .invoke(rulesType -> {
                                            String key = rulesType != null && rulesType.getId() != null
                                                    ? rulesType.getId().toString()
                                                    : String.valueOf(link.getId());
                                            map.put(key, link.getValue());
                                        })
                                        .replaceWithVoid());
                            }
                            return fetchChain.replaceWith(() -> {
                                dto.ruleTypes = map;
                                return dto;
                            });
                        });

            case Arrangements ->
                new ArrangementXArrangement()
                        .builder(session)
                        .where(ArrangementXArrangement_.parentArrangementID, Equals, arrangement)
                        .inActiveRange()
                        .inDateRange()
                        .getAll()
                        .chain(list -> {
                            Map<String, String> map = new LinkedHashMap<>();
                            Uni<Void> fetchChain = Uni.createFrom().voidItem();
                            for (ArrangementXArrangement link : list) {
                                fetchChain = fetchChain.chain(() -> session.fetch(link.getChildArrangementID())
                                        .invoke(child -> {
                                            String key = child != null && child.getId() != null
                                                    ? child.getId().toString()
                                                    : String.valueOf(link.getId());
                                            map.put(key, link.getValue());
                                        })
                                        .replaceWithVoid());
                            }
                            return fetchChain.replaceWith(() -> {
                                dto.arrangements = map;
                                return dto;
                            });
                        });
        };
    }

    /**
     * Fetches arrangement data using a single optimized native SQL query.
     * Each requested classification and arrangement type is returned as a rich object
     * containing the entity reference (id + name), the stored relationship value,
     * and the relationship row's warehouseCreatedTimestamp.
     *
     * <p>The SQL uses CTEs to resolve entity IDs by name, then joins the relationship
     * tables to return one row per matched relationship. Results are tagged with a
     * source discriminator ('classification' or 'type') via UNION ALL so a single
     * database round-trip fetches everything.
     *
     * <p>Example response:
     * <pre>{@code
     * {
     *   "arrangementId": "...",
     *   "classifications": [
     *     { "classification": { "id": "...", "name": "Status" }, "value": "Active", "timestamp": "2025-..." }
     *   ],
     *   "types": [
     *     { "type": { "id": "...", "name": "Order" }, "value": "PO-2025", "timestamp": "2025-..." }
     *   ]
     * }
     * }</pre>
     */
    @POST
    @Path("{requestingSystemName}/pivot")
    @Operation(
            summary = "Pivot-read arrangement relationships",
            description =
                    "Single optimised native-SQL (UNION ALL) read returning rich entries (entity ref + value + timestamp) for the requested classification and type names in one database round-trip.")
    @ApiResponse(responseCode = "200", description = "Pivoted classifications/types returned")
    @ApiResponse(responseCode = "500", description = "Pivot query failure")
    public Uni<ArrangementPivotResponse> findPivoted(
            @Parameter(description = "Owning enterprise name") @PathParam("enterprise") String enterpriseName,
            @Parameter(description = "Requesting system name (security scope)") @PathParam("requestingSystemName")
                    String requestingSystemName,
            ArrangementPivotRequest request) {
        UUID arrangementId = request.arrangementId;
        return SessionUtils.<ArrangementPivotResponse>withActivityMasterStateless(
                enterpriseName,
                requestingSystemName,
                (Tuple4<Mutiny.StatelessSession, IEnterprise<?, ?>, ISystems<?, ?>, UUID[]> tuple) -> {
                    Mutiny.StatelessSession session = tuple.getItem1();

                    List<String> classificationNames =
                            request.classifications != null ? request.classifications : Collections.emptyList();
                    List<String> typeNames = request.types != null ? request.types : Collections.emptyList();

                    ArrangementPivotResponse response = new ArrangementPivotResponse();
                    response.arrangementId = arrangementId;

                    if (classificationNames.isEmpty() && typeNames.isEmpty()) {
                        return Uni.createFrom().item(response);
                    }

                    // ── Build a UNION ALL query returning one row per matched relationship ──
                    // Columns: source ('classification'|'type'), entity_id, entity_name, value, timestamp
                    Map<String, Object> params = new LinkedHashMap<>();
                    params.put("arrId", arrangementId);
                    List<String> unionParts = new ArrayList<>();

                    if (!classificationNames.isEmpty()) {
                        for (int i = 0; i < classificationNames.size(); i++) {
                            params.put("cls_" + i, classificationNames.get(i));
                        }
                        StringBuilder clsSql = new StringBuilder();
                        clsSql.append("""
                                SELECT 'classification' AS source,
                                       c.classificationid::text AS entity_id,
                                       c.classificationdesc AS entity_name,
                                       xc.value,
                                       xc.warehousecreatedtimestamp::text AS ts
                                FROM arrangement.arrangementxclassification xc
                                JOIN classification.classification c ON c.classificationid = xc.classificationid
                                WHERE xc.arrangementid = :arrId
                                  AND xc.effectivefromdate <= current_timestamp
                                  AND xc.effectivetodate > current_timestamp
                                  AND c.classificationdesc IN (""");
                        for (int i = 0; i < classificationNames.size(); i++) {
                            if (i > 0) clsSql.append(", ");
                            clsSql.append(":cls_").append(i);
                        }
                        clsSql.append(")");
                        unionParts.add(clsSql.toString());
                    }

                    if (!typeNames.isEmpty()) {
                        for (int i = 0; i < typeNames.size(); i++) {
                            params.put("typ_" + i, typeNames.get(i));
                        }
                        StringBuilder typSql = new StringBuilder();
                        typSql.append("""
                                SELECT 'type' AS source,
                                       at.arrangementtypeid::text AS entity_id,
                                       at.arrangementtypename AS entity_name,
                                       xat.value,
                                       xat.warehousecreatedtimestamp::text AS ts
                                FROM arrangement.arrangementxarrangementtype xat
                                JOIN arrangement.arrangementtype at ON at.arrangementtypeid = xat.arrangementtypeid
                                WHERE xat.arrangementid = :arrId
                                  AND xat.effectivefromdate <= current_timestamp
                                  AND xat.effectivetodate > current_timestamp
                                  AND at.arrangementtypename IN (""");
                        for (int i = 0; i < typeNames.size(); i++) {
                            if (i > 0) typSql.append(", ");
                            typSql.append(":typ_").append(i);
                        }
                        typSql.append(")");
                        unionParts.add(typSql.toString());
                    }

                    String nativeSql = String.join("\nUNION ALL\n", unionParts);
                    log.debug("Pivot SQL: {}", nativeSql);

                    var nativeQuery = session.createNativeQuery(nativeSql);
                    for (var entry : params.entrySet()) {
                        nativeQuery.setParameter(entry.getKey(), entry.getValue());
                    }

                    return nativeQuery
                            .getResultList()
                            .map(rows -> {
                                List<PivotEntry> clsList = new ArrayList<>();
                                List<PivotEntry> typList = new ArrayList<>();

                                for (Object rowObj : rows) {
                                    Object[] cols = (Object[]) rowObj;
                                    String source = cols[0] != null ? cols[0].toString() : "";
                                    String entityId = cols[1] != null ? cols[1].toString() : null;
                                    String entityName = cols[2] != null ? cols[2].toString() : null;
                                    String value = cols[3] != null ? cols[3].toString() : null;
                                    String timestamp = cols[4] != null ? cols[4].toString() : null;

                                    PivotEntry entry = new PivotEntry();
                                    entry.value = value;
                                    entry.timestamp = timestamp;

                                    switch (source) {
                                        case "classification" -> {
                                            entry.entity = new EntityRef(entityId, entityName);
                                            clsList.add(entry);
                                        }
                                        case "type" -> {
                                            entry.entity = new EntityRef(entityId, entityName);
                                            typList.add(entry);
                                        }
                                    }
                                }

                                if (!clsList.isEmpty()) response.classifications = clsList;
                                if (!typList.isEmpty()) response.types = typList;
                                return response;
                            })
                            .onFailure()
                            .invoke(e -> log.error(
                                    "Error in pivot query for arrangement {} in enterprise {} system {}: {}",
                                    arrangementId,
                                    enterpriseName,
                                    requestingSystemName,
                                    e.getMessage(),
                                    e));
                });
    }

    @POST
    @Path("{requestingSystemName}/create")
    @Operation(
            summary = "Create an arrangement",
            description =
                    "Creates an arrangement with its primary type/classification, then persists supplied relationships asynchronously. The response echoes the submitted DTO immediately. Supply an optional 'event' block to associate this create with an event (records the action + a change summary).")
    @ApiResponse(responseCode = "200", description = "Arrangement created; relationships persist asynchronously")
    @ApiResponse(responseCode = "500", description = "Creation failure")
    public Uni<ArrangementDTO> create(
            @Parameter(description = "Owning enterprise name") @PathParam("enterprise") String enterpriseName,
            @Parameter(description = "Requesting system name (security scope)") @PathParam("requestingSystemName")
                    String requestingSystemName,
            ArrangementCreateDTO dto) {
        // Run the create inside the managed session/transaction. The create MUST use the session
        // provided by withActivityMaster — passing null leaves the EntityAssist query builder without
        // an entity manager (NPE in QueryBuilder.getQuery()).
        boolean hasRelationships = (dto.classifications != null && !dto.classifications.isEmpty())
                || (dto.parties != null && !dto.parties.isEmpty())
                || (dto.resources != null && !dto.resources.isEmpty())
                || (dto.rules != null && !dto.rules.isEmpty())
                || (dto.products != null && !dto.products.isEmpty())
                || (dto.childArrangements != null && !dto.childArrangements.isEmpty());

        // Holds the new arrangement id so the fire-and-forget relationship writes can be dispatched
        // AFTER the create transaction has committed — see below.
        AtomicReference<UUID> createdArrangementId = new AtomicReference<>();

        return SessionUtils.<ArrangementDTO>withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                    Mutiny.StatelessSession session = tuple.getItem1();
                    ISystems<?, ?> system = tuple.getItem3();
                    UUID[] token = tuple.getItem4();
                    return arrangementsService
                            .create(session, dto.key, dto.type, dto.classification, dto.typeValue, system, token)
                            .map(arrangement -> {
                                createdArrangementId.set(arrangement.getId());
                                return buildCreateResponseFromDto((Arrangement) arrangement, dto);
                            });
                })
                .onItem()
                .invoke(response -> {
                    // The relationship writes and the event association each run on their OWN session. They must
                    // therefore only be dispatched once THIS create transaction has committed, otherwise their
                    // arrangementsService.find(...) cannot see the new (still uncommitted) arrangement and fails
                    // with "jakarta.persistence.NoResultException: No result found for query" — silently dropping
                    // the classifications/resources. Dispatching from .onItem() of the completed session block
                    // guarantees the row is visible to the new sessions.
                    UUID arrangementId = createdArrangementId.get();
                    if (arrangementId == null) {
                        return;
                    }
                    if (hasRelationships) {
                        persistCreateRelationshipsAsync(enterpriseName, requestingSystemName, arrangementId, dto);
                    }
                    eventActionSupport.recordArrangementAction(
                            enterpriseName, requestingSystemName, dto.event, true, arrangementId);
                })
                .onFailure()
                .invoke(e -> log.error(
                        "Error creating arrangement for enterprise {} and system {}: {}",
                        enterpriseName,
                        requestingSystemName,
                        e.getMessage(),
                        e));
    }

    // ──────────────────────────────────────────────────────────────────────────
    // Fire-and-forget relationship persistence
    // ──────────────────────────────────────────────────────────────────────────

    private void persistCreateRelationshipsAsync(
            String enterpriseName, String requestingSystemName, UUID arrangementId, ArrangementCreateDTO dto) {
        String label = "arrangement " + arrangementId;

        if (dto.classifications != null && !dto.classifications.isEmpty()) {
            SessionUtils.fireAndForget(
                    SessionUtils.withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                        Mutiny.StatelessSession s = tuple.getItem1();
                        ISystems<?, ?> sys = tuple.getItem3();
                        UUID[] token = tuple.getItem4();
                        return arrangementsService
                                .find(s, arrangementId, sys, token)
                                .chain(arrangement -> {
                                    Uni<Void> chain = Uni.createFrom().voidItem();
                                    for (var entry : dto.classifications.entrySet()) {
                                        chain = chain.chain(() -> arrangement
                                                .addOrUpdateClassification(
                                                        s, entry.getKey(), entry.getValue(), sys, token)
                                                .replaceWithVoid());
                                    }
                                    return chain;
                                });
                    }),
                    label + " classifications");
        }
        if (dto.parties != null && !dto.parties.isEmpty()) {
            SessionUtils.fireAndForget(
                    SessionUtils.withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                        Mutiny.StatelessSession s = tuple.getItem1();
                        ISystems<?, ?> sys = tuple.getItem3();
                        UUID[] token = tuple.getItem4();
                        return arrangementsService
                                .find(s, arrangementId, sys, token)
                                .chain(arrangement -> {
                                    Uni<Void> chain = Uni.createFrom().voidItem();
                                    for (var entry : dto.parties.entrySet()) {
                                        String classificationName = entry.getKey();
                                        UUID partyId = parseUuidOrNull(entry.getValue(), label + " parties");
                                        if (partyId == null) continue;
                                        chain = chain.chain(() -> involvedPartyService
                                                .find(s, partyId)
                                                .chain(party -> arrangement
                                                        .addOrUpdateInvolvedParty(
                                                                s, classificationName, party, null, null, sys, token)
                                                        .replaceWithVoid()));
                                    }
                                    return chain;
                                });
                    }),
                    label + " parties");
        }
        if (dto.resources != null && !dto.resources.isEmpty()) {
            SessionUtils.fireAndForget(
                    SessionUtils.withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                        Mutiny.StatelessSession s = tuple.getItem1();
                        ISystems<?, ?> sys = tuple.getItem3();
                        UUID[] token = tuple.getItem4();
                        return arrangementsService
                                .find(s, arrangementId, sys, token)
                                .chain(arrangement -> {
                                    Uni<Void> chain = Uni.createFrom().voidItem();
                                    for (var entry : dto.resources.entrySet()) {
                                        String classificationName = entry.getKey();
                                        UUID riId = parseUuidOrNull(entry.getValue(), label + " resources");
                                        if (riId == null) continue;
                                        chain = chain.chain(() -> resourceItemService
                                                .findByUUID(s, riId)
                                                .chain(ri -> arrangement
                                                        .addOrUpdateResourceItem(
                                                                s, classificationName, ri, null, null, sys, token)
                                                        .replaceWithVoid()));
                                    }
                                    return chain;
                                });
                    }),
                    label + " resources");
        }
        if (dto.rules != null && !dto.rules.isEmpty()) {
            SessionUtils.fireAndForget(
                    SessionUtils.withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                        Mutiny.StatelessSession s = tuple.getItem1();
                        ISystems<?, ?> sys = tuple.getItem3();
                        UUID[] token = tuple.getItem4();
                        return arrangementsService
                                .find(s, arrangementId, sys, token)
                                .chain(arrangement -> {
                                    Uni<Void> chain = Uni.createFrom().voidItem();
                                    for (var entry : dto.rules.entrySet()) {
                                        chain = chain.chain(() -> arrangement
                                                .addOrUpdateRules(
                                                        s, entry.getKey(), null, null, entry.getValue(), sys, token)
                                                .replaceWithVoid());
                                    }
                                    return chain;
                                });
                    }),
                    label + " rules");
        }
        if (dto.products != null && !dto.products.isEmpty()) {
            SessionUtils.fireAndForget(
                    SessionUtils.withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                        Mutiny.StatelessSession s = tuple.getItem1();
                        ISystems<?, ?> sys = tuple.getItem3();
                        UUID[] token = tuple.getItem4();
                        return arrangementsService
                                .find(s, arrangementId, sys, token)
                                .chain(arrangement -> {
                                    Uni<Void> chain = Uni.createFrom().voidItem();
                                    for (var entry : dto.products.entrySet()) {
                                        chain = chain.chain(() -> arrangement
                                                .addOrUpdateProduct(
                                                        s, entry.getKey(), null, null, entry.getValue(), sys, token)
                                                .replaceWithVoid());
                                    }
                                    return chain;
                                });
                    }),
                    label + " products");
        }
        if (dto.childArrangements != null && !dto.childArrangements.isEmpty()) {
            SessionUtils.fireAndForget(
                    SessionUtils.withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                        Mutiny.StatelessSession s = tuple.getItem1();
                        ISystems<?, ?> sys = tuple.getItem3();
                        UUID[] token = tuple.getItem4();
                        return arrangementsService
                                .find(s, arrangementId, sys, token)
                                .chain(arrangement -> {
                                    Uni<Void> chain = Uni.createFrom().voidItem();
                                    for (var entry : dto.childArrangements.entrySet()) {
                                        String classificationName = entry.getKey();
                                        UUID childId = parseUuidOrNull(entry.getValue(), label + " childArrangements");
                                        if (childId == null) continue;
                                        String hierarchyValue = parseHierarchyValue(entry.getValue());
                                        chain = chain.chain(() -> arrangementsService
                                                .find(s, childId, sys, token)
                                                .chain(child -> arrangement
                                                        .addChild(
                                                                s,
                                                                (Arrangement) child,
                                                                classificationName,
                                                                hierarchyValue,
                                                                sys,
                                                                token)
                                                        .replaceWithVoid()));
                                    }
                                    return chain;
                                });
                    }),
                    label + " childArrangements");
        }
    }

    private void persistUpdateRelationshipsAsync(
            String enterpriseName, String requestingSystemName, UUID arrangementId, ArrangementUpdateDTO dto) {
        String label = "arrangement " + arrangementId;

        if (hasEntries(dto.classifications)) {
            SessionUtils.fireAndForget(
                    SessionUtils.withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                        Mutiny.StatelessSession s = tuple.getItem1();
                        ISystems<?, ?> sys = tuple.getItem3();
                        UUID[] token = tuple.getItem4();
                        return arrangementsService
                                .find(s, arrangementId, sys, token)
                                .chain(arrangement -> {
                                    Uni<Void> chain = Uni.createFrom().voidItem();
                                    chain = chainAddOrUpdate(
                                            chain,
                                            dto.classifications,
                                            (name, value) -> arrangement
                                                    .addOrUpdateClassification(s, name, value, sys, token)
                                                    .replaceWithVoid());
                                    chain = chainDelete(
                                            chain,
                                            dto.classifications,
                                            name -> arrangement
                                                    .removeClassification(s, name, null, sys, token)
                                                    .replaceWithVoid());
                                    return chain;
                                });
                    }),
                    label + " classifications");
        }
        if (hasEntries(dto.types)) {
            SessionUtils.fireAndForget(
                    SessionUtils.withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                        Mutiny.StatelessSession s = tuple.getItem1();
                        ISystems<?, ?> sys = tuple.getItem3();
                        UUID[] token = tuple.getItem4();
                        return arrangementsService
                                .find(s, arrangementId, sys, token)
                                .chain(arrangement -> {
                                    Uni<Void> chain = Uni.createFrom().voidItem();
                                    chain = chainAddOrUpdate(
                                            chain,
                                            dto.types,
                                            (name, value) -> updateArrangementTypeValue(
                                                    s, arrangement, name, value, sys, token));
                                    chain = chainDeleteByExpire(
                                            chain,
                                            dto.types,
                                            s,
                                            arrangement,
                                            ArrangementXArrangementType.class,
                                            ArrangementXArrangementType_.arrangement,
                                            ArrangementXArrangementType::getType,
                                            type -> type != null ? type.getName() : null);
                                    return chain;
                                });
                    }),
                    label + " types");
        }
        if (hasEntries(dto.parties)) {
            SessionUtils.fireAndForget(
                    SessionUtils.withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                        Mutiny.StatelessSession s = tuple.getItem1();
                        ISystems<?, ?> sys = tuple.getItem3();
                        UUID[] token = tuple.getItem4();
                        return arrangementsService
                                .find(s, arrangementId, sys, token)
                                .chain(arrangement -> {
                                    Uni<Void> chain = Uni.createFrom().voidItem();
                                    if (dto.parties.addOrUpdate != null) {
                                        for (var e : dto.parties.addOrUpdate.entrySet()) {
                                            String classificationName = e.getKey();
                                            UUID partyId =
                                                    parseUuidOrNull(e.getValue(), label + " parties addOrUpdate");
                                            if (partyId == null) continue;
                                            chain = chain.chain(() -> involvedPartyService
                                                    .find(s, partyId)
                                                    .chain(party -> arrangement
                                                            .addOrUpdateInvolvedParty(
                                                                    s,
                                                                    classificationName,
                                                                    party,
                                                                    null,
                                                                    null,
                                                                    sys,
                                                                    token)
                                                            .replaceWithVoid()));
                                        }
                                    }
                                    chain = chainDeleteByExpire(
                                            chain,
                                            dto.parties,
                                            s,
                                            arrangement,
                                            ArrangementXInvolvedParty.class,
                                            ArrangementXInvolvedParty_.arrangementID,
                                            ArrangementXInvolvedParty::getInvolvedPartyID,
                                            ip -> ip != null && ip.getId() != null
                                                    ? ip.getId().toString()
                                                    : null);
                                    return chain;
                                });
                    }),
                    label + " parties");
        }
        if (hasEntries(dto.resources)) {
            SessionUtils.fireAndForget(
                    SessionUtils.withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                        Mutiny.StatelessSession s = tuple.getItem1();
                        ISystems<?, ?> sys = tuple.getItem3();
                        UUID[] token = tuple.getItem4();
                        return arrangementsService
                                .find(s, arrangementId, sys, token)
                                .chain(arrangement -> {
                                    Uni<Void> chain = Uni.createFrom().voidItem();
                                    if (dto.resources.addOrUpdate != null) {
                                        for (var e : dto.resources.addOrUpdate.entrySet()) {
                                            String classificationName = e.getKey();
                                            UUID riId = parseUuidOrNull(e.getValue(), label + " resources addOrUpdate");
                                            if (riId == null) continue;
                                            chain = chain.chain(() -> resourceItemService
                                                    .findByUUID(s, riId)
                                                    .chain(ri -> arrangement
                                                            .addOrUpdateResourceItem(
                                                                    s, classificationName, ri, null, null, sys, token)
                                                            .replaceWithVoid()));
                                        }
                                    }
                                    chain = chainDeleteByExpire(
                                            chain,
                                            dto.resources,
                                            s,
                                            arrangement,
                                            ArrangementXResourceItem.class,
                                            ArrangementXResourceItem_.arrangementID,
                                            ArrangementXResourceItem::getResourceItemID,
                                            ri -> ri != null && ri.getId() != null
                                                    ? ri.getId().toString()
                                                    : null);
                                    return chain;
                                });
                    }),
                    label + " resources");
        }
        if (hasEntries(dto.rules)) {
            SessionUtils.fireAndForget(
                    SessionUtils.withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                        Mutiny.StatelessSession s = tuple.getItem1();
                        ISystems<?, ?> sys = tuple.getItem3();
                        UUID[] token = tuple.getItem4();
                        return arrangementsService
                                .find(s, arrangementId, sys, token)
                                .chain(arrangement -> {
                                    Uni<Void> chain = Uni.createFrom().voidItem();
                                    chain = chainAddOrUpdate(
                                            chain,
                                            dto.rules,
                                            (name, value) -> arrangement
                                                    .addOrUpdateRules(s, name, null, null, value, sys, token)
                                                    .replaceWithVoid());
                                    chain = chainDeleteByExpire(
                                            chain,
                                            dto.rules,
                                            s,
                                            arrangement,
                                            ArrangementXRules.class,
                                            ArrangementXRules_.arrangement,
                                            ArrangementXRules::getRulesID,
                                            rule -> rule != null && rule.getId() != null
                                                    ? rule.getId().toString()
                                                    : null);
                                    return chain;
                                });
                    }),
                    label + " rules");
        }
        if (hasEntries(dto.products)) {
            SessionUtils.fireAndForget(
                    SessionUtils.withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                        Mutiny.StatelessSession s = tuple.getItem1();
                        ISystems<?, ?> sys = tuple.getItem3();
                        UUID[] token = tuple.getItem4();
                        return arrangementsService
                                .find(s, arrangementId, sys, token)
                                .chain(arrangement -> {
                                    Uni<Void> chain = Uni.createFrom().voidItem();
                                    chain = chainAddOrUpdate(
                                            chain,
                                            dto.products,
                                            (name, value) -> arrangement
                                                    .addOrUpdateProduct(s, name, null, null, value, sys, token)
                                                    .replaceWithVoid());
                                    chain = chainDeleteByExpire(
                                            chain,
                                            dto.products,
                                            s,
                                            arrangement,
                                            ArrangementXProduct.class,
                                            ArrangementXProduct_.arrangementID,
                                            ArrangementXProduct::getProductID,
                                            product -> product != null && product.getId() != null
                                                    ? product.getId().toString()
                                                    : null);
                                    return chain;
                                });
                    }),
                    label + " products");
        }
        if (hasEntries(dto.ruleTypes)) {
            SessionUtils.fireAndForget(
                    SessionUtils.withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                        Mutiny.StatelessSession s = tuple.getItem1();
                        ISystems<?, ?> sys = tuple.getItem3();
                        UUID[] token = tuple.getItem4();
                        return arrangementsService
                                .find(s, arrangementId, sys, token)
                                .chain(arrangement -> {
                                    Uni<Void> chain = Uni.createFrom().voidItem();
                                    chain = chainAddOrUpdate(
                                            chain,
                                            dto.ruleTypes,
                                            (name, value) -> arrangement
                                                    .addOrUpdateRuleTypes(s, name, null, null, value, sys, token)
                                                    .replaceWithVoid());
                                    chain = chainDelete(
                                            chain,
                                            dto.ruleTypes,
                                            name -> arrangement
                                                    .removeRuleTypes(s, name, null, null, null, sys, token)
                                                    .replaceWithVoid());
                                    return chain;
                                });
                    }),
                    label + " ruleTypes");
        }
        if (hasEntries(dto.childArrangements)) {
            SessionUtils.fireAndForget(
                    SessionUtils.withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                        Mutiny.StatelessSession s = tuple.getItem1();
                        ISystems<?, ?> sys = tuple.getItem3();
                        UUID[] token = tuple.getItem4();
                        return arrangementsService
                                .find(s, arrangementId, sys, token)
                                .chain(arrangement -> {
                                    Uni<Void> chain = Uni.createFrom().voidItem();
                                    if (dto.childArrangements.addOrUpdate != null) {
                                        for (var e : dto.childArrangements.addOrUpdate.entrySet()) {
                                            String classificationName = e.getKey();
                                            UUID childId = parseUuidOrNull(
                                                    e.getValue(), label + " childArrangements addOrUpdate");
                                            if (childId == null) continue;
                                            String hierarchyValue = parseHierarchyValue(e.getValue());
                                            chain = chain.chain(() -> arrangementsService
                                                    .find(s, childId, sys, token)
                                                    .chain(child -> arrangement
                                                            .addChild(
                                                                    s,
                                                                    (Arrangement) child,
                                                                    classificationName,
                                                                    hierarchyValue,
                                                                    sys,
                                                                    token)
                                                            .replaceWithVoid()));
                                        }
                                    }
                                    chain = chainDeleteByExpire(
                                            chain,
                                            dto.childArrangements,
                                            s,
                                            arrangement,
                                            ArrangementXArrangement.class,
                                            ArrangementXArrangement_.parentArrangementID,
                                            ArrangementXArrangement::getChildArrangementID,
                                            child -> child != null && child.getId() != null
                                                    ? child.getId().toString()
                                                    : null);
                                    return chain;
                                });
                    }),
                    label + " childArrangements");
        }
    }

    Uni<Void> updateArrangementTypeValue(
            Mutiny.StatelessSession session,
            IArrangement<?, ?> arrangement,
            String typeName,
            String value,
            ISystems<?, ?> system,
            UUID... token) {
        // The REST map is keyed by type name, not by relationship classification.
        return arrangementsService
                .findArrangementType(session, typeName, system, token)
                .chain(type -> arrangement.addOrUpdateArrangementType(
                        session,
                        com.guicedee.activitymaster.fsdm.client.services.classifications.DefaultClassifications
                                .NoClassification.toString(),
                        type,
                        null,
                        value,
                        system,
                        token))
                .replaceWithVoid();
    }

    // ──────────────────────────────────────────────────────────────────────────
    // DTO-based response builders (no DB round-trip)
    // ──────────────────────────────────────────────────────────────────────────

    private ArrangementDTO buildCreateResponseFromDto(Arrangement arrangement, ArrangementCreateDTO dto) {
        ArrangementDTO response = new ArrangementDTO();
        response.arrangementId = arrangement.getId();
        response.classifications = dto.classifications != null ? new LinkedHashMap<>(dto.classifications) : null;
        response.parties = dto.parties != null ? new LinkedHashMap<>(dto.parties) : null;
        response.resources = dto.resources != null ? new LinkedHashMap<>(dto.resources) : null;
        response.rules = dto.rules != null ? new LinkedHashMap<>(dto.rules) : null;
        response.products = dto.products != null ? new LinkedHashMap<>(dto.products) : null;
        response.arrangements = dto.childArrangements != null ? new LinkedHashMap<>(dto.childArrangements) : null;
        return response;
    }

    private ArrangementDTO buildUpdateResponseFromDto(UUID arrangementId, ArrangementUpdateDTO dto) {
        ArrangementDTO response = new ArrangementDTO();
        response.arrangementId = arrangementId;
        if (dto.classifications != null && dto.classifications.addOrUpdate != null)
            response.classifications = new LinkedHashMap<>(dto.classifications.addOrUpdate);
        if (dto.types != null && dto.types.addOrUpdate != null)
            response.types = new LinkedHashMap<>(dto.types.addOrUpdate);
        if (dto.parties != null && dto.parties.addOrUpdate != null)
            response.parties = new LinkedHashMap<>(dto.parties.addOrUpdate);
        if (dto.resources != null && dto.resources.addOrUpdate != null)
            response.resources = new LinkedHashMap<>(dto.resources.addOrUpdate);
        if (dto.rules != null && dto.rules.addOrUpdate != null)
            response.rules = new LinkedHashMap<>(dto.rules.addOrUpdate);
        if (dto.products != null && dto.products.addOrUpdate != null)
            response.products = new LinkedHashMap<>(dto.products.addOrUpdate);
        if (dto.ruleTypes != null && dto.ruleTypes.addOrUpdate != null)
            response.ruleTypes = new LinkedHashMap<>(dto.ruleTypes.addOrUpdate);
        if (dto.childArrangements != null && dto.childArrangements.addOrUpdate != null)
            response.arrangements = new LinkedHashMap<>(dto.childArrangements.addOrUpdate);
        return response;
    }

    /**
     * Builds the {@link ArrangementDTO} response after arrangement creation,
     * fetching the relevant includes in a fresh session.
     * Retained for find endpoint.
     */
    private Uni<ArrangementDTO> buildCreateResponse(
            String enterpriseName, String requestingSystemName, Arrangement arrangement, ArrangementCreateDTO dto) {
        return SessionUtils.<ArrangementDTO>withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
            Mutiny.StatelessSession session = tuple.getItem1();

            ArrangementDTO response = new ArrangementDTO();
            response.arrangementId = arrangement.getId();

            List<ArrangementDataIncludes> includes = new ArrayList<>();
            includes.add(ArrangementDataIncludes.Types);
            includes.add(ArrangementDataIncludes.Classifications);
            if (dto.parties != null && !dto.parties.isEmpty()) includes.add(ArrangementDataIncludes.Parties);
            if (dto.resources != null && !dto.resources.isEmpty()) includes.add(ArrangementDataIncludes.Resources);
            if (dto.rules != null && !dto.rules.isEmpty()) includes.add(ArrangementDataIncludes.Rules);
            if (dto.products != null && !dto.products.isEmpty()) includes.add(ArrangementDataIncludes.Products);
            if (dto.childArrangements != null && !dto.childArrangements.isEmpty())
                includes.add(ArrangementDataIncludes.Arrangements);

            Uni<ArrangementDTO> fetchChain = Uni.createFrom().item(response);
            for (ArrangementDataIncludes include : includes) {
                fetchChain = fetchChain.chain(
                        d -> fetchInclude(session, arrangement, d, include, tuple.getItem3(), tuple.getItem4()));
            }
            return fetchChain;
        });
    }

    /**
     * Updates an existing arrangement's relationships.
     * Each relationship type supports {@code addOrUpdate} (upsert by name) and {@code delete} (expire by name).
     * All keys are <b>names</b> — classification names, type names, product names, rule names, rule type names.
     * For child arrangements, keys are UUID strings.
     *
     * <pre>{@code
     * PUT /{enterprise}/arrangement/{system}/{arrangementId}
     * {
     *   "classifications": {
     *     "addOrUpdate": { "Status": "Active", "Priority": "High" },
     *     "delete": ["Deprecated"]
     *   },
     *   "types": {
     *     "addOrUpdate": { "Invoice": "INV-2025-001" }
     *   },
     *   "ruleTypes": {
     *     "addOrUpdate": { "ValidationRule": "Enabled" },
     *     "delete": ["OldRule"]
     *   }
     * }
     * }</pre>
     */
    @PUT
    @Path("{requestingSystemName}/update")
    @Operation(
            summary = "Update an arrangement",
            description =
                    "Applies addOrUpdate (upsert by name) and delete (expire by name) operations to each relationship category. Child arrangement keys are UUID strings. Persistence is fire-and-forget; the response echoes the intended addOrUpdate state. Supply an optional 'event' block to associate this update with an event (records the action + a change summary).")
    @ApiResponse(responseCode = "200", description = "Update accepted; relationships persist asynchronously")
    @ApiResponse(responseCode = "500", description = "Update failure")
    public Uni<ArrangementDTO> update(
            @Parameter(description = "Owning enterprise name") @PathParam("enterprise") String enterpriseName,
            @Parameter(description = "Requesting system name (security scope)") @PathParam("requestingSystemName")
                    String requestingSystemName,
            ArrangementUpdateDTO dto) {
        UUID arrangementId = dto.arrangementId;
        // Step 1: Find the arrangement in its own session (just to validate it exists)
        return SessionUtils.<UUID>withActivityMasterStateless(enterpriseName, requestingSystemName, tuple -> {
                    Mutiny.StatelessSession session = tuple.getItem1();
                    ISystems<?, ?> system = tuple.getItem3();
                    UUID[] identityToken = tuple.getItem4();
                    return arrangementsService
                            .find(session, arrangementId, system, identityToken)
                            .map(IRootEntity::getId);
                })
                .map(foundId -> {
                    // Step 2: Fire-and-forget relationship persistence
                    persistUpdateRelationshipsAsync(enterpriseName, requestingSystemName, foundId, dto);

                    // Optionally associate this update with an event (fire-and-forget)
                    eventActionSupport.recordArrangementAction(
                            enterpriseName, requestingSystemName, dto.event, false, foundId);

                    // Step 3: Build response immediately from the DTO input
                    return buildUpdateResponseFromDto(arrangementId, dto);
                })
                .onFailure()
                .invoke(e -> log.error(
                        "Error updating arrangement {} for enterprise {} and system {}: {}",
                        arrangementId,
                        enterpriseName,
                        requestingSystemName,
                        e.getMessage(),
                        e));
    }

    // ── Update helper methods ──

    /**
     * Chains addOrUpdate operations for a {@link RelationshipUpdateEntry}.
     */
    private Uni<Void> chainAddOrUpdate(
            Uni<Void> chain,
            RelationshipUpdateEntry entry,
            java.util.function.BiFunction<String, String, Uni<Void>> addOrUpdateFn) {
        if (entry == null || entry.addOrUpdate == null || entry.addOrUpdate.isEmpty()) return chain;
        for (var e : entry.addOrUpdate.entrySet()) {
            chain = chain.chain(() -> addOrUpdateFn.apply(e.getKey(), e.getValue()));
        }
        return chain;
    }

    /**
     * Chains delete (expire) operations for a {@link RelationshipUpdateEntry} that has a dedicated remove method.
     */
    private Uni<Void> chainDelete(
            Uni<Void> chain, RelationshipUpdateEntry entry, java.util.function.Function<String, Uni<Void>> deleteFn) {
        if (entry == null || entry.delete == null || entry.delete.isEmpty()) return chain;
        for (String name : entry.delete) {
            chain = chain.chain(() -> deleteFn.apply(name));
        }
        return chain;
    }

    /**
     * Chains delete (expire) operations by querying the relationship table, matching by the related entity's name/id,
     * and expiring matched rows. Used for relationship types that don't have a dedicated remove method.
     *
     * @param <L>             the link/relationship entity type
     * @param <R>             the related entity type
     * @param linkClass       the relationship entity class (e.g. ArrangementXProduct.class)
     * @param arrangementAttr the SingularAttribute linking to the arrangement
     * @param relatedGetter   extracts the related entity from the link row
     * @param nameExtractor   extracts the name/ID string from the related entity for matching against the delete list
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private <L extends WarehouseBaseTable<L, ?, UUID>, R> Uni<Void> chainDeleteByExpire(
            Uni<Void> chain,
            RelationshipUpdateEntry entry,
            Mutiny.StatelessSession session,
            IArrangement<?, ?> arrangement,
            Class<L> linkClass,
            jakarta.persistence.metamodel.SingularAttribute arrangementAttr,
            java.util.function.Function<L, R> relatedGetter,
            java.util.function.Function<R, String> nameExtractor) {
        if (entry == null || entry.delete == null || entry.delete.isEmpty()) return chain;

        Set<String> namesToDelete = new HashSet<>(entry.delete);

        return chain.chain(() -> {
            try {
                L instance = linkClass.getDeclaredConstructor().newInstance();
                return ((com.guicedee.activitymaster.fsdm.client.services.builders.IQueryBuilderSCD)
                                instance.builder(session).where(arrangementAttr, Equals, arrangement))
                        .inActiveRange()
                        .inDateRange()
                        .getAll()
                        .chain(list -> {
                            Uni<Void> expireChain = Uni.createFrom().voidItem();
                            for (Object row : (List<?>) list) {
                                L link = (L) row;
                                expireChain = expireChain.chain(() -> {
                                    R relatedProxy = relatedGetter.apply(link);
                                    return session.fetch(relatedProxy).chain(related -> {
                                        String name = nameExtractor.apply(related);
                                        if (name != null && namesToDelete.contains(name)) {
                                            return ((WarehouseBaseTable) link)
                                                    .expire(session)
                                                    .replaceWithVoid();
                                        }
                                        return Uni.createFrom().voidItem();
                                    });
                                });
                            }
                            return expireChain;
                        });
            } catch (Exception e) {
                log.error(
                        "Failed to instantiate link class {} for expire: {}",
                        linkClass.getSimpleName(),
                        e.getMessage(),
                        e);
                return Uni.createFrom().voidItem();
            }
        });
    }

    /**
     * Determines which {@link ArrangementDataIncludes} to fetch based on which relationship types
     * were modified in the update DTO.
     */
    private List<ArrangementDataIncludes> determineIncludes(ArrangementUpdateDTO dto) {
        List<ArrangementDataIncludes> includes = new ArrayList<>();
        if (hasEntries(dto.types)) includes.add(ArrangementDataIncludes.Types);
        // if (hasEntries(dto.classifications)) includes.add(ArrangementDataIncludes.Classifications);
        includes.add(ArrangementDataIncludes.Classifications);
        if (hasEntries(dto.parties)) includes.add(ArrangementDataIncludes.Parties);
        // if (hasEntries(dto.resources)) includes.add(ArrangementDataIncludes.Resources);
        includes.add(ArrangementDataIncludes.Resources);
        if (hasEntries(dto.rules)) includes.add(ArrangementDataIncludes.Rules);
        if (hasEntries(dto.products)) includes.add(ArrangementDataIncludes.Products);
        if (hasEntries(dto.ruleTypes)) includes.add(ArrangementDataIncludes.RuleTypes);
        if (hasEntries(dto.childArrangements)) includes.add(ArrangementDataIncludes.Arrangements);
        // Always include types and classifications if nothing else was requested
        if (includes.isEmpty()) {
            includes.add(ArrangementDataIncludes.Types);
            includes.add(ArrangementDataIncludes.Classifications);
        }
        return includes;
    }

    private boolean hasEntries(RelationshipUpdateEntry entry) {
        if (entry == null) return false;
        return (entry.addOrUpdate != null && !entry.addOrUpdate.isEmpty())
                || (entry.delete != null && !entry.delete.isEmpty());
    }

    /**
     * Parses a UUID from a string that may contain a {@code _suffix} after the 36-char UUID
     * (e.g. {@code "2c7c36bf-ec6d-4b70-a664-47366d3aec0d_71"}).
     * Returns {@code null} and logs a warning if the value is not a valid UUID.
     */
    private UUID parseUuidOrNull(String value, String context) {
        if (value == null) return null;
        String uuidPart = value;
        if (value.length() > 36 && value.charAt(36) == '_') {
            uuidPart = value.substring(0, 36);
        }
        try {
            return UUID.fromString(uuidPart);
        } catch (IllegalArgumentException e) {
            log.warn("Skipping invalid UUID '{}' in {}", value, context);
            return null;
        }
    }

    /**
     * Extracts the optional hierarchy value suffix from a string in the format {@code UUID_suffix}.
     * Returns {@code null} if no suffix is present.
     */
    private String parseHierarchyValue(String value) {
        if (value != null && value.length() > 37 && value.charAt(36) == '_') {
            return value.substring(37);
        }
        return null;
    }
}
