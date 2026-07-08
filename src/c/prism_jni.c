#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <math.h>

#include "com_nse_prism_PrismNativeEngine.h"

static const char* scenario_name_for_id(jint scenario_id) {
    switch (scenario_id) {
        case 1: return "Equity Derivatives";
        case 2: return "Commodity Derivatives";
        case 3: return "Cash Equities";
        case 4: return "Dynamic Disablement";
        default: return "Custom Scenario";
    }
}

static const char* action_for_utilization(double utilization) {
    if (utilization >= 1.0) return "DISABLE";
    if (utilization >= 0.9) return "WARNING_90";
    if (utilization >= 0.8) return "WARNING_80";
    if (utilization >= 0.7) return "WARNING_70";
    return "NORMAL";
}

JNIEXPORT jstring JNICALL Java_com_nse_prism_PrismNativeEngine_evaluateScenario(JNIEnv *env, jobject obj, jint scenario_id) {
    time_t now = time(NULL);
    double base = 0.55 + ((scenario_id * 13) % 20) / 100.0;
    double oscillation = sin((double)now / (scenario_id + 2.0)) * 0.08;
    double utilization = base + oscillation;
    if (utilization > 1.0) utilization = 1.0;
    if (utilization < 0.2) utilization = 0.2;

    double penalty = 100000.0 * utilization + (scenario_id * 5000.0);
    const char* action = action_for_utilization(utilization);
    const char* scenario_name = scenario_name_for_id(scenario_id);

    char buffer[512];
    snprintf(buffer, sizeof(buffer), "%s|CALCULATED|%.4f|%s|%.2f|%ld",
             scenario_name, utilization, action, penalty, (long)now);

    return (*env)->NewStringUTF(env, buffer);
}

JNIEXPORT jstring JNICALL Java_com_nse_prism_PrismNativeEngine_evaluateAllScenarios(JNIEnv *env, jobject obj) {
    char buffer[2048] = {0};
    for (jint i = 1; i <= 4; ++i) {
        jstring result = Java_com_nse_prism_PrismNativeEngine_evaluateScenario(env, obj, i);
        const char* text = (*env)->GetStringUTFChars(env, result, NULL);
        strncat(buffer, text, sizeof(buffer) - strlen(buffer) - 1);
        (*env)->ReleaseStringUTFChars(env, result, text);
        if (i < 4) {
            strncat(buffer, "\n", sizeof(buffer) - strlen(buffer) - 1);
        }
    }
    return (*env)->NewStringUTF(env, buffer);
}
