#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdbool.h>
#include <math.h>

#define MAX_MEMBERS 1024
#define MAX_POSITIONS 4096

typedef struct {
    char member_id[32];
    double cash;
    double bank_guarantees;
    double fdr;
    double government_securities;
    double initial_margin;
    double extreme_loss_margin;
    int disablement_count;
} member_state_t;

typedef struct {
    char symbol[32];
    int quantity;
    double price;
} position_t;

typedef struct {
    member_state_t members[MAX_MEMBERS];
    int member_count;
    position_t positions[MAX_POSITIONS];
    int position_count;
} risk_engine_t;

static double calculate_effective_collateral(const member_state_t* member) {
    double total = member->cash + member->bank_guarantees + member->fdr + member->government_securities;
    return total - 5000000.0;
}

static double calculate_utilization(const member_state_t* member) {
    double collateral = calculate_effective_collateral(member);
    if (collateral <= 0.0) {
        return INFINITY;
    }
    return (member->initial_margin + member->extreme_loss_margin) / collateral;
}

static const char* action_for_utilization(double utilization) {
    if (utilization >= 1.0) return "DISABLE";
    if (utilization >= 0.9) return "WARNING_90";
    if (utilization >= 0.8) return "WARNING_80";
    if (utilization >= 0.7) return "WARNING_70";
    return "NORMAL";
}

static double equity_derivative_penalty(double shortfall_amount, int consecutive_days) {
    if (consecutive_days > 3) {
        return shortfall_amount * 0.05;
    }
    return shortfall_amount * 0.01;
}

static double commodity_oi_penalty(double limit_exceeded, double closing_price, int days_violation, bool is_over_two_percent) {
    double raw_penalty = limit_exceeded * closing_price * days_violation * 0.02;
    double floor = 10000.0;
    double ceiling = 10000.0;
    if (is_over_two_percent) {
        return fmax(raw_penalty, floor);
    }
    return fmin(raw_penalty, ceiling);
}

static double cash_equity_penalty(double shortage_amount) {
    return shortage_amount * 0.0007;
}

void risk_engine_init(risk_engine_t* engine) {
    memset(engine, 0, sizeof(*engine));
}

void risk_engine_add_member(risk_engine_t* engine, const char* member_id, double cash, double bank_guarantees, double fdr, double government_securities) {
    if (engine->member_count >= MAX_MEMBERS) {
        fprintf(stderr, "Member limit reached\n");
        return;
    }

    member_state_t* member = &engine->members[engine->member_count++];
    memset(member, 0, sizeof(*member));
    strncpy(member->member_id, member_id, sizeof(member->member_id) - 1);
    member->cash = cash;
    member->bank_guarantees = bank_guarantees;
    member->fdr = fdr;
    member->government_securities = government_securities;
}

void risk_engine_add_position(risk_engine_t* engine, const char* symbol, int quantity, double price) {
    if (engine->position_count >= MAX_POSITIONS) {
        fprintf(stderr, "Position limit reached\n");
        return;
    }

    position_t* position = &engine->positions[engine->position_count++];
    memset(position, 0, sizeof(*position));
    strncpy(position->symbol, symbol, sizeof(position->symbol) - 1);
    position->quantity = quantity;
    position->price = price;
}

void risk_engine_evaluate(risk_engine_t* engine) {
    for (int i = 0; i < engine->member_count; ++i) {
        member_state_t* member = &engine->members[i];
        double utilization = calculate_utilization(member);
        const char* action = action_for_utilization(utilization);
        printf("member=%s utilization=%.4f action=%s effective_collateral=%.2f\n",
               member->member_id, utilization, action, calculate_effective_collateral(member));

        if (strcmp(action, "DISABLE") == 0) {
            member->disablement_count++;
            printf("disablement_count=%d\n", member->disablement_count);
        }
    }

    for (int i = 0; i < engine->position_count; ++i) {
        const position_t* position = &engine->positions[i];
        double penalty = commodity_oi_penalty(100.0, position->price, 1, true);
        printf("position=%s quantity=%d penalty=%.2f\n", position->symbol, position->quantity, penalty);
    }
}

int main(void) {
    risk_engine_t engine;
    risk_engine_init(&engine);

    risk_engine_add_member(&engine, "CM001", 8000000.0, 2000000.0, 1000000.0, 500000.0);
    risk_engine_add_member(&engine, "CM002", 2000000.0, 500000.0, 500000.0, 500000.0);
    risk_engine_add_position(&engine, "NIFTY", 100, 20000.0);
    risk_engine_add_position(&engine, "GOLD", 50, 7000.0);
    risk_engine_evaluate(&engine);
    return 0;
}
