# test-credit harness v2
Feature: The deployed service is connected to what it depends on

  Needs no test data, so it works from the first deploy for any app whose health endpoint reports
  on something outside the app, such as its database. It is the floor, not the whole suite: add
  journeys.

  Scenario: The service can reach what it depends on
    When the service's health is checked
    Then every dependency it reports on is up
