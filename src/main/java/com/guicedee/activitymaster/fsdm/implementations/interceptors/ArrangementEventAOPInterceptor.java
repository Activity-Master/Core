package com.guicedee.activitymaster.fsdm.implementations.interceptors;

import com.google.inject.Inject;
import com.guicedee.activitymaster.fsdm.client.services.IClassificationService;
import com.guicedee.activitymaster.fsdm.client.services.SessionUtils;
import com.guicedee.activitymaster.fsdm.client.services.administration.ActivityMasterConfiguration;
import com.guicedee.activitymaster.fsdm.client.services.annotations.*;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.arrangements.IArrangement;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.enterprise.IEnterprise;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.events.IEvent;
import com.guicedee.activitymaster.fsdm.client.services.builders.warehouse.systems.ISystems;
import com.guicedee.activitymaster.fsdm.client.services.exceptions.ActivityMasterException;
import com.guicedee.activitymaster.fsdm.client.services.exceptions.ClassificationException;
import com.guicedee.client.IGuiceContext;
import com.guicedee.client.utils.Pair;
import io.smallrye.mutiny.Uni;
import lombok.extern.java.Log;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.hibernate.reactive.mutiny.Mutiny;

import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

import static com.guicedee.activitymaster.fsdm.SystemsService.*;
import static com.guicedee.activitymaster.fsdm.client.services.IActivityMasterService.*;
import static com.guicedee.activitymaster.fsdm.client.services.classifications.EnterpriseClassificationDataConcepts.*;
import static com.guicedee.client.IGuiceContext.get;

@Log
public class ArrangementEventAOPInterceptor implements MethodInterceptor {
    @Inject
    private ActivityMasterConfiguration configuration;

    @Inject
    private IClassificationService<?> classificationService;

    @Override
    public Object invoke(MethodInvocation methodInvocation) throws Throwable {
        IEvent<?, ?> currentEvent = EventsAOPInterceptor.getCurrentEvent();

        // Check if enterprise is ready and event exists
        if (configuration.getApplicationEnterpriseName() == null
                || currentEvent == null
                || currentEvent.getId() == null) {
            return methodInvocation.proceed();
        }

        // Proceed with method invocation
        Object result = methodInvocation.proceed();

        if (result instanceof Uni) {
            return ((Uni<?>) result).onItem().call(() -> processArrangements(methodInvocation, currentEvent));
        } else {
            processArrangements(methodInvocation, currentEvent)
                    .subscribe()
                    .with(
                            item -> log.info("Arrangement processed successfully"),
                            error -> log.log(Level.SEVERE, "Error processing arrangements", error));
            return result;
        }
    }

    private Uni<Void> processArrangements(MethodInvocation methodInvocation, IEvent<?, ?> currentEvent) {
        String enterpriseName = configuration.getApplicationEnterpriseName();
        ArrangementEvent arrangementEvent = methodInvocation.getMethod().getAnnotation(ArrangementEvent.class);
        var refObject = getRefObject(methodInvocation);

        return SessionUtils.<Void>withActivityMaster(enterpriseName, ActivityMasterSystemName, tuple -> {
            Mutiny.StatelessSession session = tuple.getItem1();
            return Uni.createFrom()
                    .item((IEnterprise<?, ?>) tuple.getItem2())
                    .chain(enterprise -> {
                        List<Uni<?>> operations = new ArrayList<>();
                        for (Pair<Arrangement, IArrangement<?, ?>> pair : refObject) {
                            if (pair.getValue() == null) continue;
                            String classification = pair.getKey().value();

                            operations.add(checkClassificationExists(session, classification, enterprise)
                                    .chain(() -> getISystem(session, ActivityMasterSystemName, enterprise))
                                    .chain(system -> getISystemToken(session, ActivityMasterSystemName, enterprise)
                                            .chain(token -> currentEvent.addArrangement(
                                                    session,
                                                    pair.getValue(),
                                                    classification,
                                                    arrangementEvent.classificationName(),
                                                    system,
                                                    token)))
                                    .onFailure()
                                    .invoke(error -> log.log(
                                            Level.SEVERE, "Error processing arrangement: " + classification, error)));
                        }

                        if (operations.isEmpty()) return Uni.createFrom().voidItem();
                        Uni<?> chain = operations.get(0);
                        for (int i = 1; i < operations.size(); i++) {
                            final int idx = i;
                            chain = chain.chain(() -> operations.get(idx));
                        }
                        return chain.replaceWithVoid();
                    })
                    .chain(() -> {
                        if (methodInvocation.getMethod().isAnnotationPresent(LogItem.class)) {
                            LogItemEventAOPInterceptor logItemEventAOPInterceptor =
                                    get(LogItemEventAOPInterceptor.class);
                            // Note: This might be tricky because we don't have the result here if it's called from a
                            // chain
                            // But LogItem usually applies to the method itself.
                            return Uni.createFrom().voidItem(); // Placeholder
                        }
                        return Uni.createFrom().voidItem();
                    });
        });
    }

    private Uni<Void> checkClassificationExists(
            Mutiny.StatelessSession session, String classificationName, IEnterprise<?, ?> enterprise) {
        return getISystem(session, ActivityMasterSystemName, enterprise)
                .chain(system -> getISystemToken(session, ActivityMasterSystemName, enterprise)
                        .chain(token -> {
                            return classificationService
                                    .find(session, classificationName, system, token)
                                    .onFailure()
                                    .recoverWithUni(() -> classificationService.create(
                                            session,
                                            classificationName,
                                            classificationName,
                                            EventXArrangement,
                                            system,
                                            0,
                                            "LogItemTypes",
                                            token))
                                    .replaceWith(Uni.createFrom().voidItem());
                        }));
    }

    private List<Pair<Arrangement, IArrangement<?, ?>>> getRefObject(MethodInvocation methodInvocation) {
        List<Pair<Arrangement, IArrangement<?, ?>>> output = new ArrayList<>();

        Parameter[] parameters = methodInvocation.getMethod().getParameters();
        for (int i = 0; i < parameters.length; i++) {
            Parameter parameter = parameters[i];
            if (parameter.isAnnotationPresent(Arrangement.class)) {
                output.add(Pair.of(parameter.getAnnotation(Arrangement.class), (IArrangement<?, ?>)
                        methodInvocation.getArguments()[i]));
            }
        }
        if (output.isEmpty()) {
            throw new ActivityMasterException("Unable to find any parameter with @Arrangement to use for listener");
        }
        return output;
    }
}
