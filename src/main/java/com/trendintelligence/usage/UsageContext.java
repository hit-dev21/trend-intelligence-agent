package com.trendintelligence.usage;

/**
 * Who a model call is made for. There is no authentication yet, so every call is anonymous; once
 * users and tenants exist, callers fill these in and budgets can be enforced per user or tenant.
 *
 * @param userId   the user the call is made for, or null
 * @param tenantId the tenant (customer organisation) the call is made for, or null
 */
public record UsageContext(String userId, String tenantId) {

    public static final UsageContext ANONYMOUS = new UsageContext(null, null);
}
