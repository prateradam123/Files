#!/usr/bin/env python3
"""Scan Java/Spring repos for evidence of each test stage.

Usage:
    python3 scan_repo.py <repo-path> [<repo-path> ...]
        [--upload-pattern REGEX]     lines in a Jenkinsfile that look like a results-service upload
                                     (default: a guess, any step whose name contains "upload" or
                                     "publish"; pass the real step name from contract §3 when known)
        [--type-strings a,b,c]       exact results-service type strings to look for in Jenkinsfiles

Prints a JSON list with one entry per repo.

This reports what is in the repo, using text patterns. It does not know whether a
stage is credited; only the dashboard does. Treat the output as a first pass and open
the example files before trusting a surprising result.

How Cucumber features are read (no Gherkin library is needed): doc strings, comments and table
rows are ignored; Background and Rule steps and tags apply to the scenarios in their scope; a
Scenario Outline counts once per Examples row (none: 0). An action is a When step, plus And/But
steps that follow a When, so an acceptance scenario is one When with no And after it. Warnings
(for example a Feature-level @single-action, which exempts nothing) are in each "warnings" list.
"""
import signal
signal.signal(signal.SIGPIPE, signal.SIG_DFL)  # exit quietly when piped into head
import argparse
import json
import os
import re
import sys
from pathlib import Path

# Never entered, at any depth.
SKIP_DIRS = {".git", "node_modules", ".gradle", ".idea"}
# Build output: skipped only at module level, never inside src/ (a Java package may be called build or out).
BUILD_OUTPUT_DIRS = {"target", "build", "out", "bin"}
SOURCE_EXT = {".java", ".kt", ".groovy"}
TYPE_DECL = re.compile(r"\b(?:class|interface|record|enum)\s+([A-Z]\w*)")
BUILD_FILES = {"pom.xml", "build.gradle", "build.gradle.kts", "libs.versions.toml"}

TEST_METHOD = re.compile(r"@(Test|ParameterizedTest|RepeatedTest|TestFactory|TestTemplate)\b")

MARKERS = {
    "contract": re.compile(
        r"@Tag\([^)]*\bcontract\b[^)]*\)|@Pact\b|@PactTestFor\b|@Provider\(|@PactBroker\b|@PactFolder\b"
        r"|@AutoConfigureStubRunner\b|PactVerificationInvocationContextProvider",
        re.I,
    ),
    "component": re.compile(r"@Tag\([^)]*\bcomponent\b[^)]*\)|@SpringBootTest\b", re.I),
    "slice": re.compile(
        r"@(WebMvcTest|WebFluxTest|DataJpaTest|DataMongoTest|DataJdbcTest|JdbcTest|JsonTest"
        r"|RestClientTest|DataRedisTest|GraphQlTest)\b"
    ),
    "spring_other": re.compile(r"SpringExtension|@ContextConfiguration\b|@SpringJUnitConfig\b"),
}

# A module, source set or package with one of these names holds post-deploy tests.
POST_DEPLOY_PATH = re.compile(
    r"(^|[-_./])(acceptance|e2e|end-?to-?end|functional|system-?tests?|bdd|smoke)([-_./]|$)", re.I
)
POST_DEPLOY_PACKAGES = {
    "acceptance", "acceptancetest", "acceptancetests", "e2e", "e2etest", "e2etests", "endtoend", "bdd", "smoke",
    "functionaltest", "functionaltests", "systemtest", "systemtests",
}
# Gradle source sets and camelCase names: e2eTest, acceptanceTest, functionalTests, systemTest.
POST_DEPLOY_CAMEL = re.compile(r"^(acceptance|e2e|end-?to-?end|functional|system|bdd|smoke)[-_]?tests?$", re.I)

BUILD_SIGNALS = {
    "spring-cloud-contract": re.compile(r"spring-cloud-(starter-)?contract"),
    "pact": re.compile(r"au\.com\.dius\.pact"),
    "wiremock": re.compile(r"wiremock", re.I),
    "testcontainers": re.compile(r"testcontainers", re.I),
    "cucumber": re.compile(r"io\.cucumber|cucumber-java"),
    "rest-assured": re.compile(r"rest-assured"),
    "karate": re.compile(r"karate", re.I),
    "failsafe": re.compile(r"maven-failsafe-plugin"),
    "jacoco": re.compile(r"jacoco", re.I),
}

SPECIFIC_MAPPING = re.compile(r"@(Get|Post|Put|Delete|Patch)Mapping\b")
REQUEST_MAPPING = re.compile(r"@RequestMapping\b")

MAIN_SIGNALS = {
    "rest_endpoints": SPECIFIC_MAPPING,
    "message_publishers": re.compile(r"\b(KafkaTemplate|RabbitTemplate|JmsTemplate|StreamBridge)\b"),
    "http_clients": re.compile(r"\b(RestTemplate|RestClient|WebClient)\b|@FeignClient\b|@HttpExchange\b|java\.net\.http\.HttpClient|\bOkHttpClient\b"),
    "message_listeners": re.compile(r"@(KafkaListener|RabbitListener|JmsListener|SqsListener|StreamListener)\b"),
    "scheduled_jobs": re.compile(r"@Scheduled\b"),
    "lambda_handlers": re.compile(r"implements\s+Request(Stream)?Handler\b"),
    "lambda_http_handlers": re.compile(r"implements\s+RequestHandler<\s*(APIGateway\w+|ApplicationLoadBalancer\w+)"),
}

# A class declaration at the start of a line (after annotations and modifiers), never one inside a comment or string.
CLASS_DECL = re.compile(
    r"^[ \t]*(?:@[\w.]+(?:\([^)]*\))?[ \t]+)*"
    r"(?:(?:public|protected|private|abstract|final|static|sealed|non-sealed|strictfp|open|data|internal|inner|value)[ \t]+)*"
    r"(?:class|interface|record|enum)[ \t]+(\w+)", re.M)
ANNOTATION_DECL = re.compile(r"@interface\s+(\w+)")
EXTENDS = re.compile(r"\bclass\s+\w+(?:<[^>{]*>)?\s+extends\s+([\w.]+)")
ANNOTATION_USE = re.compile(r"@(\w+)")
# Only tasks of type Test: tasks.register<Test>("x"), tasks.register("x", Test), task x(type: Test).
GRADLE_TEST_TASK = re.compile(
    r"""tasks\.(?:register|create)<Test>\(\s*["'](\w+)["']"""
    r"""|tasks\.(?:register|create)\(\s*["'](\w+)["']\s*,\s*Test\b"""
    r"""|task\s+(\w+)\s*\(\s*type:\s*Test\b"""
)
STAGE = re.compile(r"""stage\s*\(\s*["'](.+?)["']\s*\)""")
LIBRARY = re.compile(r"""@Library\(\s*\[?\s*["'](.+?)["']""")
POM_PARENT = re.compile(r"<parent>.*?<artifactId>\s*(.*?)\s*</artifactId>.*?</parent>", re.S)

_JAVA_TOKEN = re.compile(
    r'"""(?:\\.|[^\\])*?"""|"(?:\\.|[^"\\\n])*"|\'(?:\\.|[^\'\\\n])*\'|//[^\n]*|/\*.*?\*/', re.S)


def strip_java(text, strings=False):
    """The source without comments (newlines kept). With strings=True, string contents go too."""
    def repl(match):
        token = match.group(0)
        if token.startswith(("//", "/*")):
            return re.sub(r"[^\n]", "", token)
        if strings:
            return '""' + "\n" * token.count("\n")
        return token
    return _JAVA_TOKEN.sub(repl, text)


# --- Gherkin, read without a parser -------------------------------------------------------------

STEP_LINE = re.compile(r"^(Given|When|Then|And|But|\*)\s+(.*\S)\s*$")
SCENARIO_LINE = re.compile(r"^(Scenario Outline|Scenario Template|Scenario|Example):\s*(.*)$")
OUTLINE_WORDS = ("Scenario Outline", "Scenario Template")
EXAMPLES_LINE = re.compile(r"^(Examples|Scenarios):")

# The scenarios the harness ships (assets/harness/acceptance-tests/.../smoke.feature): only these are exempt.
SMOKE_STEPS = {
    ("the service's health is checked", "it reports that it is up"),
    ("the service's health is checked", "every dependency it reports on is up"),
}


def norm_step(text):
    return " ".join(text.lower().replace("’", "'").split())


def parse_feature(text):
    """Return (feature_tags, scenarios). Each scenario: title, tags (its own and its Rule's), steps,
    background (steps in scope), runs (how many times Cucumber runs it), outline.
    Doc strings, comments and table rows are ignored."""
    feature_tags, scenarios = [], []
    pending, rule_tags = [], []
    bg_feature, bg_rule = [], []
    in_rule, current, target = False, None, None
    in_doc, delim = False, ""
    in_examples, header_seen = False, False
    for raw in text.splitlines():
        line = raw.strip()
        if in_doc:
            if line.startswith(delim):
                in_doc = False
            continue
        if line.startswith('"""') or line.startswith("```"):
            if line.count(line[:3]) < 2:
                in_doc, delim = True, line[:3]
            continue
        if not line or line.startswith("#"):
            continue
        if line.startswith("@"):
            pending += [t for t in re.split(r"\s+", line.split(" #")[0].strip()) if t.startswith("@")]
            continue
        if line.startswith("|"):
            if in_examples and current is not None:
                if header_seen:
                    current["runs"] += 1
                else:
                    header_seen = True
            continue
        if line.startswith("Feature:"):
            feature_tags, pending = pending, []
            current, target, in_rule = None, None, False
            continue
        if line.startswith("Rule:"):
            rule_tags, pending, in_rule = pending, [], True
            bg_rule, current, target, in_examples = [], None, None, False
            continue
        if line.startswith("Background:"):
            pending, current, in_examples = [], None, False
            if in_rule:
                bg_rule = []
                target = bg_rule
            else:
                bg_feature = []
                target = bg_feature
            continue
        scenario = SCENARIO_LINE.match(line)
        if scenario:
            current = {"title": scenario.group(2).strip(), "tags": list(rule_tags if in_rule else []) + pending,
                       "steps": [], "background": list(bg_feature) + (list(bg_rule) if in_rule else []),
                       "outline": scenario.group(1) in OUTLINE_WORDS, "runs": 0}
            current["runs"] = 0 if current["outline"] else 1
            scenarios.append(current)
            target, pending, in_examples = current["steps"], [], False
            continue
        if EXAMPLES_LINE.match(line):
            if current is not None:
                current["tags"] += pending
                in_examples, header_seen = True, False
            pending = []
            continue
        step = STEP_LINE.match(line)
        if step and target is not None:
            target.append((step.group(1), step.group(2)))
    return feature_tags, scenarios


def count_actions(steps):
    """How many action steps: When steps, plus And/But steps that follow a When."""
    actions, section = 0, None
    for keyword, _text in steps:
        if keyword in ("Given", "When", "Then"):
            section = keyword
        if section == "When":
            actions += 1
    return actions


# --- files --------------------------------------------------------------------------------------

def walk(root):
    root = Path(root)
    for dirpath, dirnames, filenames in os.walk(root):
        inside_src = "src" in Path(dirpath).relative_to(root).parts
        dirnames[:] = [d for d in dirnames
                       if d not in SKIP_DIRS and (inside_src or d not in BUILD_OUTPUT_DIRS)]
        for name in filenames:
            yield Path(dirpath) / name


def read(path):
    try:
        return path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return ""


def split_source_path(rel):
    """Return (module, source_set, package_parts) for a path such as
    orders/src/test/java/com/example/FooTest.java, or None if it is not under src/<set>/<lang>/."""
    parts = rel.parts
    if "src" not in parts:
        return None
    i = parts.index("src")
    if len(parts) < i + 4:
        return None
    return "/".join(parts[:i]), parts[i + 1], parts[i + 3:-1]


def post_deploy_name(part):
    return part.lower() in POST_DEPLOY_PACKAGES or bool(POST_DEPLOY_CAMEL.match(part))


def is_post_deploy(module, source_set, package_parts):
    if POST_DEPLOY_PATH.search(module) or any(post_deploy_name(m) for m in module.split("/")):
        return True
    if POST_DEPLOY_PATH.search(source_set) or post_deploy_name(source_set):
        return True
    return any(post_deploy_name(p) for p in package_parts)


def scan(repo):
    repo = Path(repo).resolve()
    result = {"repo": repo.name, "path": str(repo)}
    if not repo.is_dir():
        result["error"] = "not a directory"
        return result

    build_text, build_files, modules = "", [], set()
    test_files, main_counts = [], {k: 0 for k in MAIN_SIGNALS}
    main_types = set()   # the app's own classes, to tell a unit test that never touches the app
    contract_files, pact_files, feature_files = [], [], []
    jenkinsfiles, spinnaker = [], []

    for path in walk(repo):
        rel = path.relative_to(repo)
        name = path.name
        if name in BUILD_FILES:
            build_text += "\n" + read(path)
            build_files.append(str(rel))
            if name != "libs.versions.toml":
                modules.add(str(rel.parent) if str(rel.parent) != "." else "(root)")
        elif name.startswith("Jenkinsfile") or name.endswith(".jenkinsfile"):
            jenkinsfiles.append(path)
        elif name.lower() == "dinghyfile" or ("spinnaker" in str(rel).lower()
                                              and path.suffix not in SOURCE_EXT and not name.endswith(".feature")):
            spinnaker.append(str(rel))
        elif name.endswith(".feature"):
            feature_files.append((rel, read(path)))
        elif "resources" in rel.parts and "contracts" in rel.parts:
            contract_files.append(str(rel))
        elif "pacts" in rel.parts and name.endswith(".json"):
            pact_files.append(str(rel))
        elif path.suffix in SOURCE_EXT:
            where = split_source_path(rel)
            if where is None:
                continue
            module, source_set, package_parts = where
            text = strip_java(read(path))
            if source_set == "main":
                main_types.update(TYPE_DECL.findall(text))
                # Endpoints: method-level mappings; a class-level @RequestMapping is only a prefix.
                specific = len(SPECIFIC_MAPPING.findall(text))
                main_counts["rest_endpoints"] += specific if specific else len(REQUEST_MAPPING.findall(text))
                main_counts["message_listeners"] += len(MAIN_SIGNALS["message_listeners"].findall(text))
                main_counts["scheduled_jobs"] += len(MAIN_SIGNALS["scheduled_jobs"].findall(text))
                for key in ("lambda_handlers", "lambda_http_handlers"):
                    main_counts[key] += len(MAIN_SIGNALS[key].findall(text))
                # Clients and publishers: count the classes that use one, not every mention.
                for key in ("http_clients", "message_publishers"):
                    main_counts[key] += 1 if MAIN_SIGNALS[key].search(text) else 0
            else:
                test_files.append((rel, module, source_set, package_parts, text))

    # Markers can come from a base class or a home-made annotation, so resolve those.
    # Classes are keyed by file path; a base class is found by name, and every file with that name counts.
    own, parent_of, annotations_used, annotation_defs, by_name, declared_in = {}, {}, {}, {}, {}, {}
    for rel, _m, _s, _p, text in test_files:
        key = str(rel)
        hits = {k for k, pattern in MARKERS.items() if pattern.search(text)}
        own[key] = hits
        annotations_used[key] = set(ANNOTATION_USE.findall(text))
        for decl in ANNOTATION_DECL.findall(text):
            annotation_defs.setdefault(decl, set()).update(hits)
        code = strip_java(text, strings=True)
        declared = CLASS_DECL.findall(code)
        if declared:
            cls = rel.stem if rel.stem in declared else declared[0]
            declared_in[key] = cls
            by_name.setdefault(cls, []).append(key)
            ext = EXTENDS.search(code)
            if ext:
                parent_of[key] = ext.group(1).split(".")[-1]

    def effective(key, seen=None):
        seen = seen if seen is not None else set()
        if key in seen or key not in own:
            return set()
        seen.add(key)
        hits = set(own[key])
        for used in annotations_used.get(key, ()):
            hits |= annotation_defs.get(used, set())
        for parent_key in by_name.get(parent_of.get(key, ""), ()):
            hits |= effective(parent_key, seen)
        return hits

    # A test class that checks nothing about the app: no assertion or verification at all, once trivial
    # ones such as assertTrue(true) are removed. A lone contextLoads test is the usual case.
    TRIVIAL = re.compile(r"assert(?:True|That)\s*\(\s*true\s*\)(?:\s*\.isTrue\(\))?|assertFalse\s*\(\s*false\s*\)")
    CHECKS = re.compile(r"\bassert\w*\s*\(|\bverify\w*\s*\(|\.andExpect\s*\(|\.then\(\)|\bexpect\w*\s*\(|\bfail\s*\(|"
                        r"\.statusCode\s*\(|\.isEqualTo\s*\(|\bthrows\b.*Assertion|\bAssertions\.")

    def never_touches_the_app(text):
        """A plain unit test that names none of the app's classes checks arithmetic, not the app."""
        code = re.sub(r"//[^\n]*|/\*.*?\*/|^\s*(?:import|package)\b[^\n]*", "", text, flags=re.S | re.M)
        return bool(main_types) and not any(re.search(r"\b" + re.escape(name) + r"\b", code) for name in main_types)

    def asserts_nothing(text):
        code = re.sub(r"//[^\n]*|/\*.*?\*/|^\s*(?:import|package)\b[^\n]*", "", text, flags=re.S | re.M)
        return not CHECKS.search(TRIVIAL.sub("", code))

    buckets = {k: {"classes": 0, "tests": 0, "examples": [], "hollow": []}
               for k in ("unit", "component", "contract", "post_deploy", "slice", "spring_other")}
    for rel, module, source_set, package_parts, text in test_files:
        tests = len(TEST_METHOD.findall(text))
        if tests == 0:
            continue
        hits = effective(str(rel))
        if is_post_deploy(module, source_set, package_parts):
            kind = "post_deploy"
        else:
            kind = next((k for k in ("contract", "component", "slice", "spring_other") if k in hits), "unit")
        bucket = buckets[kind]
        if asserts_nothing(text) or (kind == "unit" and never_touches_the_app(text)):
            # Listed, and not counted as a test of this kind: it proves nothing about the app.
            bucket["hollow"].append(str(rel))
            continue
        bucket["classes"] += 1
        bucket["tests"] += tests
        if len(bucket["examples"]) < 5:
            bucket["examples"].append(str(rel))

    # Feature files: post-deploy if they sit in a post-deploy module or folder; component if the
    # same module starts the app in-process for Cucumber (@CucumberContextConfiguration).
    # A module that does that AND has @SpringBootTest runs its features in-process whatever the folder
    # is called, so they are component, with a warning.
    cucumber_spring_modules = {module for _r, module, _s, _p, text in test_files
                               if "@CucumberContextConfiguration" in text}
    spring_boot_test_modules = {module for _r, module, _s, _p, text in test_files if "@SpringBootTest" in text}
    in_process_modules = cucumber_spring_modules & spring_boot_test_modules
    features = {k: {"feature_files": 0, "scenarios": 0, "examples": []}
                for k in ("component", "post_deploy", "unclassified")}
    for kind in features:
        features[kind]["warnings"] = []
    steps_by_folder = {"acceptance": {}, "e2e": {}}
    misfiled = []
    single_action_e2e = []
    reclassified = {}
    for rel, feature_text in feature_files:
        feature_tags, scenarios_in_file = parse_feature(feature_text)
        scenarios = sum(s["runs"] for s in scenarios_in_file)
        parts = rel.parts
        module = "/".join(parts[:parts.index("src")]) if "src" in parts else ""
        looks_post_deploy = bool(POST_DEPLOY_PATH.search(module) or any(post_deploy_name(part) for part in parts[:-1]))
        if module in in_process_modules:
            kind = "component"
            if looks_post_deploy:
                reclassified.setdefault(module or "(root)", []).append(str(rel))
        elif looks_post_deploy:
            kind = "post_deploy"
        elif module in cucumber_spring_modules or "component" in [part.lower() for part in parts[:-1]] \
                or "@component" in feature_tags:
            # Started in-process by Cucumber-Spring, or kept in a component folder, or tagged @component
            # (an app without Spring, such as a plain Lambda, has no @CucumberContextConfiguration).
            kind = "component"
        else:
            kind = "unclassified"
        features[kind]["feature_files"] += 1
        features[kind]["scenarios"] += scenarios
        for s in scenarios_in_file:
            if s["outline"] and s["runs"] == 0:
                features[kind]["warnings"].append(f"{rel}: outline '{s['title']}' has no Examples rows, so it runs 0 scenarios")
        if kind == "post_deploy":
            lowered = [part.lower() for part in parts[parts.index("src"):-1]] if "src" in parts else []
            folder = ("e2e" if {"e2e", "e2etest", "e2etests", "endtoend"} & set(lowered)
                      else "acceptance" if {"acceptance", "acceptancetest", "acceptancetests"} & set(lowered) else "unsorted")
            by_folder = features[kind].setdefault("scenarios_by_folder", {"acceptance": 0, "e2e": 0, "unsorted": 0})
            by_folder[folder] += scenarios
            if "@single-action" in feature_tags:
                features[kind]["warnings"].append(
                    f"{rel}: @single-action on the Feature exempts nothing; tag the scenarios that really are single-action")
            if folder in steps_by_folder:
                for s in scenarios_in_file:
                    steps = tuple(norm_step(t) for _k, t in s["steps"])
                    if not steps:
                        continue
                    # One entry per scenario: its steps, so the same test in both folders can be spotted.
                    steps_by_folder[folder][steps] = s["title"]
                    title = s["title"]
                    actions = count_actions(s["background"]) + count_actions(s["steps"])
                    # Acceptance: exactly one action. E2E: a journey of two or more.
                    # Only the harness's own floor scenarios are exempt; anything else in smoke.feature is judged.
                    is_smoke = steps in SMOKE_STEPS
                    tagged_single = "@single-action" in s["tags"]
                    if is_smoke:
                        features[kind]["smoke_scenarios"] = features[kind].get("smoke_scenarios", 0) + 1
                    elif folder == "e2e" and actions == 1 and tagged_single:
                        single_action_e2e.append(title)
                    elif (folder == "acceptance" and actions != 1) or (folder == "e2e" and actions < 2):
                        misfiled.append({"folder": folder, "scenario": title, "actions": actions})
        if len(features[kind]["examples"]) < 5:
            features[kind]["examples"].append(str(rel))
    for module, files in sorted(reclassified.items()):
        features["component"]["warnings"].append(
            f"{len(files)} feature file(s) in {module} sit under a post-deploy-looking name (for example {files[0]}) but the "
            "module starts the app in-process (@CucumberContextConfiguration and @SpringBootTest), so they are counted as "
            "component. If they also run against a deployed service, split them.")
    features["post_deploy"]["misfiled"] = misfiled
    features["post_deploy"]["single_action_e2e"] = single_action_e2e
    features["post_deploy"]["duplicated_in_both"] = sorted(
        title for steps, title in steps_by_folder["acceptance"].items() if steps in steps_by_folder["e2e"])

    frameworks = sorted(k for k, pattern in BUILD_SIGNALS.items() if pattern.search(build_text))
    is_maven = any(f.endswith("pom.xml") for f in build_files)
    is_gradle = any("build.gradle" in f for f in build_files)
    parent = POM_PARENT.search(build_text)
    gradle_test_tasks = {a or b or c for a, b, c in GRADLE_TEST_TASK.findall(build_text) if (a or b or c)}
    # Tasks registered in a loop: ['component', 'contract'].each { type -> tasks.register("${type}Test", Test) ...
    for names, var in re.findall(r"\[([^\]]+)\]\.each\s*\{\s*(\w+)\s*->", build_text):
        suffix = re.search(r"tasks\.register\(\s*\"\$\{?" + var + r"\}?(\w*)\"", build_text)
        if suffix:
            gradle_test_tasks |= {name.strip(" '\"") + suffix.group(1) for name in names.split(",")}
    gradle_test_tasks = sorted(gradle_test_tasks)

    contract_framework = ("spring-cloud-contract" if "spring-cloud-contract" in frameworks
                          else "pact" if "pact" in frameworks else None)

    stages = {
        "unit": dict(buckets["unit"], tests_found=buckets["unit"]["classes"] > 0),
        "component": dict(
            buckets["component"],
            cucumber=dict(features["component"], spring_configuration=bool(cucumber_spring_modules)),
            tests_found=bool(buckets["component"]["classes"] or features["component"]["scenarios"]),
        ),
        "contract": dict(
            buckets["contract"],
            framework=contract_framework,
            contract_files=len(contract_files),
            pact_files=len(pact_files),
            tests_found=bool(buckets["contract"]["classes"] or contract_files or pact_files),
        ),
        "post_deploy": dict(
            buckets["post_deploy"],
            cucumber=features["post_deploy"],
            tests_found=bool(buckets["post_deploy"]["classes"] or features["post_deploy"]["scenarios"]),
        ),
    }

    result.update({
        "build_tool": "maven" if is_maven else "gradle" if is_gradle else None,
        "modules": sorted(modules),
        "maven_parent": parent.group(1) if parent else None,
        "gradle_test_tasks": gradle_test_tasks,
        "frameworks": frameworks,
        "stages": stages,
        "other_tests": {"slice": buckets["slice"], "spring_other": buckets["spring_other"],
                        "unclassified_features": features["unclassified"]},
        "contract_role": {
            "provides": {k: main_counts[k] for k in ("rest_endpoints", "message_publishers")},
            "consumes": {k: main_counts[k] for k in ("http_clients", "message_listeners")},
        },
        # How the app's work is started. No HTTP endpoints means after-deploy tests have no way in.
        "started_by": {"http_endpoints": main_counts["rest_endpoints"],
                       "message_listeners": main_counts["message_listeners"],
                       "scheduled_jobs": main_counts["scheduled_jobs"],
                       # A Lambda handler; one that takes an API Gateway or load-balancer event is reached over HTTP.
                       "lambda_handlers": main_counts["lambda_handlers"],
                       "lambda_handlers_behind_http": main_counts["lambda_http_handlers"]},
        "spinnaker_files": sorted(spinnaker)[:20],
    })
    return result, jenkinsfiles, repo


def known(value, text):
    """True if the text carries this whole value: COMPONENT is not found inside COMPONENT_TEST."""
    return bool(re.search(r"(?<![A-Za-z0-9_])" + re.escape(value) + r"(?![A-Za-z0-9_])", text))


def strip_pipeline_comments(text):
    """Blank block comments, whole-line comments and trailing // comments; line numbers do not move."""
    text = re.sub(r"/\*.*?\*/", lambda m: re.sub(r"[^\n]", "", m.group(0)), text, flags=re.S)
    lines = []
    for line in text.splitlines():
        if line.lstrip().startswith(("//", "#")):
            lines.append("")
        else:
            lines.append(re.sub(r"(?<=\s)//.*$", "", line))
    return lines


def statement(lines, i):
    """The call that starts on line i, joined across lines while its brackets are open or it ends in a backslash."""
    out = lines[i]
    depth = out.count("(") - out.count(")")
    j = i
    while (depth > 0 or out.rstrip().endswith("\\")) and j + 1 < len(lines) and j - i < 12:
        j += 1
        out += " " + lines[j].strip()
        depth = out.count("(") - out.count(")")
    return out


# Used when no --upload-pattern is given: any step whose name contains "upload" or "publish",
# except common Jenkins steps that publish reports rather than test results for credit.
DEFAULT_UPLOAD = (r"\b(?!publishHTML\b|publishChecks\b|publishCoverage\b)"
                  r"[A-Za-z_][\w.]*(?:upload|publish)\w*")


def scan_pipelines(jenkinsfiles, repo, upload_pattern, type_strings):
    out = []
    for path in sorted(jenkinsfiles):
        text = read(path)
        lines = strip_pipeline_comments(text)
        # Values named only in comments do not count as being in the pipeline.
        code = "\n".join(lines)
        uploads = [(n, line) for n, line in enumerate(lines, 1) if upload_pattern.search(line)]
        out.append({
            "file": str(path.relative_to(repo)),
            "libraries": LIBRARY.findall(code),
            "stages": STAGE.findall(code),
            "upload_lines": [{"line": n, "text": line.strip()[:200]} for n, line in uploads][:30],
            # Whole values only: COMPONENT must not be found inside COMPONENT_TEST.
            # Stages that live in a shared library cannot be seen from here: read the library.
            "stages_defined_in_library": bool(LIBRARY.findall(code)) and not STAGE.findall(code),
            # Upload calls that carry none of the known type values (read across lines): the usual wiring fault.
            "upload_lines_without_a_known_type": [line.strip()[:200] for n, line in uploads
                                                  if type_strings and not any(known(t, statement(lines, n - 1))
                                                                              for t in type_strings)],
            "type_strings_found": [t for t in type_strings if known(t, code)],
        })
    return out


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("repos", nargs="+")
    parser.add_argument("--upload-pattern", default=None)
    parser.add_argument("--type-strings", default="")
    args = parser.parse_args()

    guessed = args.upload_pattern is None
    upload_pattern = re.compile(DEFAULT_UPLOAD if guessed else args.upload_pattern, re.I)
    type_strings = [t.strip() for t in args.type_strings.split(",") if t.strip()]

    results = []
    for repo in args.repos:
        scanned = scan(repo)
        if isinstance(scanned, dict):
            results.append(scanned)
            continue
        result, jenkinsfiles, root = scanned
        result["pipelines"] = scan_pipelines(jenkinsfiles, root, upload_pattern, type_strings)
        # A guessed pattern can miss the real upload step or catch other steps: say so.
        result["upload_pattern"] = {"pattern": upload_pattern.pattern, "guessed": guessed}
        results.append(result)
    json.dump(results, sys.stdout, indent=2)
    sys.stdout.write("\n")


if __name__ == "__main__":
    main()
