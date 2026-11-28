package com.guicedee.activitymaster.fsdm.nativeimage;

import com.guicedee.activitymaster.fsdm.ActiveFlagService;
import com.guicedee.activitymaster.fsdm.ClassificationService;
import com.guicedee.activitymaster.fsdm.EnterpriseService;
import com.guicedee.activitymaster.fsdm.InvolvedPartyService;
import com.guicedee.activitymaster.fsdm.SystemsService;
import com.guicedee.nativeimage.GuiceNativeConfiguration;
import com.guicedee.nativeimage.GuiceNativeRegistration;

import javax.cache.annotation.CacheResult;
import java.lang.reflect.Method;

/** Prepares the JCache interception already declared by the FSDM services. */
public final class ActivityMasterNativeInterception implements GuiceNativeConfiguration {
    @Override
    public void configure(GuiceNativeRegistration registration) {
        registration.intercept(ActiveFlagService.class, ActivityMasterNativeInterception::cacheResult);
        registration.intercept(ClassificationService.class, ActivityMasterNativeInterception::cacheResult);
        registration.intercept(EnterpriseService.class, ActivityMasterNativeInterception::cacheResult);
        registration.intercept(InvolvedPartyService.class, ActivityMasterNativeInterception::cacheResult);
        registration.intercept(SystemsService.class, ActivityMasterNativeInterception::cacheResult);
    }

    private static boolean cacheResult(Method method) {
        return method.isAnnotationPresent(CacheResult.class);
    }
}
