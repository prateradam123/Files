// test-credit harness v2
package com.example.app.component;

import com.example.app.component.dependencies.ApiDependency;
import com.example.app.component.dependencies.Dependency;
import com.example.app.component.dependencies.PostgresDependency;
import com.example.app.component.dependencies.S3Dependency;
import java.util.List;

/**
 * Everything this app depends on outside itself, as the component scenarios see it. Step classes ask for
 * it with @Autowired and name what they want: dependencies.billing(), dependencies.s3(), dependencies.db().
 *
 * <p>ADAPT: this is the only component harness file that differs from app to app. List this app's own
 * dependencies here, each with a field, a method named after it, and a line in all(). Take out one the app
 * does not have: its field, its method, its line in all(), and its class files in the dependencies package
 * (S3Dependency and InMemoryS3 for S3, PostgresDependency or SqlDatabaseDependency for the database). Do not
 * add a library to the app just to make an unused class compile. Keep the examples in this comment in step
 * with what the app really has. Add a new kind as a class in the dependencies package, in the same shape as
 * the others; the optional ones (login, Kafka, a clock) are in component-optional.
 */
public final class Dependencies {

    // ADAPT: each HTTP service this app calls: a name for the failure report, and the property the app reads
    // its address from. These two are examples. Give each its own field and method, named after the service.
    private final ApiDependency billing = new ApiDependency("billing", "billing.base-url");
    private final ApiDependency customers = new ApiDependency("customers", "customers.base-url");

    private final S3Dependency s3 = new S3Dependency();

    // ADAPT: the database this app really uses. PostgreSQL: PostgresDependency, a real server in the test's
    // JVM (list lookup tables that migrations fill as constructor arguments). Anything else
    // (Oracle, MSSQLServer, MySQL): SqlDatabaseDependency("<H2 mode>") instead, and change the type below.
    // For a database that is not relational, write a class in the same shape.
    private final PostgresDependency db = new PostgresDependency();

    public ApiDependency billing() {
        return billing;
    }

    public ApiDependency customers() {
        return customers;
    }

    public S3Dependency s3() {
        return s3;
    }

    public PostgresDependency db() {
        return db;
    }

    List<Dependency> all() {
        return List.of(billing, customers, s3, db);
    }
}
