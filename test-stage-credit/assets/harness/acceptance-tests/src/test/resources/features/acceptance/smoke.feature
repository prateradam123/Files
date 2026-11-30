# test-credit harness v2
Feature: The deployed service is up

  Needs no test data, so it works from the first deploy.
  It is the floor, not the whole suite: add a scenario for each thing this service does.

  Scenario: The service is up
    When the service's health is checked
    Then it reports that it is up
