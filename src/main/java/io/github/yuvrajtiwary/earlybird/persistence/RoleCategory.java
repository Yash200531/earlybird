package io.github.yuvrajtiwary.earlybird.persistence;

/**
 * Job families. A posting gets exactly one (from tagging); a user picks several in {@code /prefs}.
 * Matching starts with "users whose roles include this posting's category".
 *
 * <p>Issue #174: product and program management, data and business analysis, and engineering management joined
 * the engineering families, since managers and analysts are among EarlyBird's main audiences. Finance and risk
 * analysts stay {@link #OTHER}.
 */
public enum RoleCategory {
    BACKEND,
    FRONTEND,
    FULLSTACK,
    MOBILE,
    DATA_ENGINEERING,
    DATA_SCIENCE_ML,
    DEVOPS_SRE_CLOUD,
    QA_TEST,
    SECURITY,
    EMBEDDED,
    /** Product, program and project managers and product owners, from APM up. */
    PRODUCT_MANAGEMENT,
    /** Data, business, product and BI analysts. */
    DATA_ANALYSIS,
    /** Engineering managers, software development managers and heads of engineering. */
    ENGINEERING_MANAGEMENT,
    OTHER
}
