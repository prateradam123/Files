#!/usr/bin/env python3
"""Work out what kind of repo each one is, and how it is deployed.

Usage:
    python3 classify_repo.py <repo-path> [<repo-path> ...]

Prints a JSON list with one entry per repo:

    type      service      a long-running app, such as a Spring Boot service in a container
              lambda       a function deployed to AWS Lambda
              library      code that is published and used by other repos, not deployed by itself
              infra        infrastructure definitions only (Terraform, CloudFormation, Helm)
              non-code     documentation, configuration or assets, with nothing to build
              unknown      none of the above could be told apart; a person should decide
    deploy    spinnaker, jenkins, none, or unknown: who appears to deploy it
    evidence  what in the repo led to that answer

This judges from file names and text patterns. It is a first pass: a person confirms the result,
and anything marked unknown, before the campaign relies on it. A Spinnaker pipeline that exists only
in the Spinnaker UI leaves no trace in the repo, so "deploy: unknown" is common for services.
"""
import signal
signal.signal(signal.SIGPIPE, signal.SIG_DFL)  # exit quietly when piped into head
import json
import os
import re
import sys
from pathlib import Path

SKIP_DIRS = {".git", "target", "build", "node_modules", ".gradle", ".idea", "out", "bin", ".terraform", "dist"}
CODE_EXT = {".java", ".kt", ".groovy", ".scala", ".py", ".js", ".ts", ".go", ".cs", ".rb"}
JVM_EXT = {".java", ".kt", ".groovy", ".scala"}
BUILD_FILES = {"pom.xml", "build.gradle", "build.gradle.kts"}

LAMBDA_CODE = re.compile(r"com\.amazonaws\.services\.lambda\.runtime|\bRequestHandler\s*<|\bRequestStreamHandler\b"
                         r"|SpringBootRequestHandler|FunctionInvoker")
LAMBDA_BUILD = re.compile(r"aws-lambda-java-core|aws-lambda-java-events|spring-cloud-function-adapter-aws"
                          r"|aws-serverless-java-container")
LAMBDA_TEMPLATE = re.compile(r"AWS::Serverless::Function|AWS::Lambda::Function")
SAM_TEMPLATE = re.compile(r"AWS::Serverless::Function")
LAMBDA_TF = re.compile(r'resource\s+"aws_lambda_function"')
ECS_TF = re.compile(r'resource\s+"aws_ecs_(service|task_definition)"')
SPRING_APP = re.compile(r"@SpringBootApplication\b")
MAIN_METHOD = re.compile(r"public\s+static\s+void\s+main\s*\(")
JENKINS_DEPLOY = re.compile(r"sam\s+deploy|aws\s+lambda\s+(update-function-code|publish-version|update-alias)"
                            r"|serverless\s+deploy|sls\s+deploy|terraform\s+apply|cdk\s+deploy"
                            r"|aws\s+ecs\s+update-service|aws\s+cloudformation\s+deploy"
                            r"|kubectl\s+(apply|set\s+image|rollout|replace|patch|create)|helm\s+(upgrade|install)"
                            r"|argocd\s+(app\s+)?(sync|set|create)", re.I)
# The README says Spinnaker deploys it: a phrase such as "deployed by/through/via Spinnaker", with no negation before it.
README_SPINNAKER = re.compile(
    r"\b(?:deployed|deploys?|deployments?|released|releases?|promoted|delivered)\s+(?:[\w-]+\s+){0,5}?(?:by|through|via|with|using|in|on)\s+(?:the\s+)?spinnaker\b"
    r"|\bspinnaker\s+(?:pipelines?\s+)?(?:deploys|releases|promotes)\b", re.I)
NEGATION = re.compile(r"\b(not|never|no|none|without|cannot|can't|isn't|aren't|wasn't|weren't|doesn't|don't|didn't|"
                      r"no\s+longer|used\s+to|formerly|previously|instead\s+of|off|stopped|ceased|migrated|moved)\b|n't\b", re.I)
JENKINS_IMAGE = re.compile(r"docker\s+(build|push)|\becr\b|jib", re.I)
PUBLISHES = re.compile(r"<distributionManagement>|maven-publish|publishing\s*\{|nexus|artifactory", re.I)


def read(path, limit=400_000):
    try:
        return path.read_text(encoding="utf-8", errors="replace")[:limit]
    except OSError:
        return ""


def readme_text(repo):
    for name in ("README.md", "README", "README.txt", "readme.md"):
        path = Path(repo) / name
        if path.is_file():
            return path.read_text(errors="replace")[:20000]
    return ""


def readme_says_spinnaker_deploys(text):
    """True if a sentence says Spinnaker deploys the app, and nothing in it before the phrase denies that."""
    for match in README_SPINNAKER.finditer(text):
        sentence_start = max(text.rfind(c, 0, match.start()) for c in ".!?\n;") + 1
        if not NEGATION.search(text[sentence_start:match.end()]):
            return True
    return False


def classify(repo):
    repo = Path(repo).resolve()
    result = {"repo": repo.name, "path": str(repo)}
    if not repo.is_dir():
        result.update({"type": "unknown", "deploy": "unknown", "evidence": ["not a directory"]})
        return result

    code_files, jvm_main, tf_files, cfn_templates, helm_charts = 0, 0, 0, 0, 0
    spring_app = main_method = lambda_code = lambda_build = lambda_template = lambda_tf = ecs_tf = False
    sam_template = False
    dockerfile = spinnaker = serverless_yml = publishes = False
    jenkins_text, build_files, other_files = "", [], 0

    for dirpath, dirnames, filenames in os.walk(repo):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        for name in filenames:
            path = Path(dirpath) / name
            rel = path.relative_to(repo)
            lower = name.lower()
            suffix = path.suffix.lower()
            if name in BUILD_FILES:
                build_files.append(str(rel))
                text = read(path)
                lambda_build = lambda_build or bool(LAMBDA_BUILD.search(text))
                publishes = publishes or bool(PUBLISHES.search(text))
            elif name.startswith("Jenkinsfile") or lower.endswith(".jenkinsfile"):
                jenkins_text += "\n" + read(path)
            elif lower == "dockerfile" or lower.startswith("dockerfile."):
                dockerfile = True
            elif lower == "dinghyfile" or "spinnaker" in str(rel).lower():
                spinnaker = True
            elif lower in ("serverless.yml", "serverless.yaml"):
                serverless_yml = True
            elif lower == "chart.yaml":
                helm_charts += 1
            elif suffix == ".tf":
                tf_files += 1
                text = read(path)
                lambda_tf = lambda_tf or bool(LAMBDA_TF.search(text))
                ecs_tf = ecs_tf or bool(ECS_TF.search(text))
            elif suffix in (".yaml", ".yml", ".json") and suffix != ".json" or lower in ("template.json",):
                text = read(path, 100_000)
                if "AWSTemplateFormatVersion" in text or "AWS::Serverless" in text:
                    cfn_templates += 1
                    lambda_template = lambda_template or bool(LAMBDA_TEMPLATE.search(text))
                    sam_template = sam_template or bool(SAM_TEMPLATE.search(text))
            elif suffix in CODE_EXT:
                code_files += 1
                parts = rel.parts
                is_main = "src" in parts and "main" in parts
                if suffix in JVM_EXT and is_main:
                    jvm_main += 1
                    text = read(path, 60_000)
                    spring_app = spring_app or bool(SPRING_APP.search(text))
                    main_method = main_method or bool(MAIN_METHOD.search(text))
                    lambda_code = lambda_code or bool(LAMBDA_CODE.search(text))
            else:
                other_files += 1

    evidence = []
    # Handler code or a SAM/serverless template says "this is a Lambda" even beside a Spring class. A Lambda
    # library in the build file, or Terraform that defines a function somewhere in the repo, does not.
    strong_lambda = lambda_code or sam_template or serverless_yml
    weak_lambda = lambda_build or lambda_template or lambda_tf
    spring_like = spring_app or (dockerfile and jvm_main)
    is_lambda = strong_lambda or (weak_lambda and not spring_like)
    iac = tf_files + cfn_templates + helm_charts
    if code_files == 0 and iac == 0:
        kind = "non-code"
        evidence.append(f"no source code and no infrastructure definitions ({other_files} other files)")
    elif code_files == 0:
        kind = "infra"
        evidence.append(f"infrastructure definitions only: {tf_files} Terraform files, "
                        f"{cfn_templates} CloudFormation templates, {helm_charts} Helm charts")
    elif is_lambda:
        kind = "lambda"
        for flag, text in ((lambda_code, "a Lambda handler class in the main source"),
                           (lambda_build, "an AWS Lambda dependency in the build file"),
                           (lambda_template, "a SAM or CloudFormation template that defines a function"),
                           (lambda_tf, "Terraform that defines aws_lambda_function"),
                           (serverless_yml, "a serverless.yml")):
            if flag:
                evidence.append(text)
    elif spring_like:
        kind = "service"
        if weak_lambda:
            evidence.append("also mentions AWS Lambda (build dependency, template or Terraform) but has no handler class "
                            "or SAM template, so it is treated as a service: check")
        if spring_app:
            evidence.append("a @SpringBootApplication class")
        if dockerfile:
            evidence.append("a Dockerfile")
        if ecs_tf:
            evidence.append("Terraform that defines an ECS service or task")
    elif jvm_main and build_files and not main_method:
        kind = "library"
        evidence.append("JVM source and a build file, with no application entry point and nothing that deploys it")
        if publishes:
            evidence.append("the build publishes an artifact")
    else:
        kind = "unknown"
        evidence.append(f"{code_files} source files, but none of the patterns for a service, a Lambda or a library matched")

    root = Path(result["path"])
    if kind == "unknown" and not list(root.glob("**/src/main/java")) and list(root.glob("**/src/test/**/*.feature")):
        kind = "test-automation"
        evidence.append("test code and feature files only, with no application code: a repo of automation tests")
    if kind == "unknown" and list(Path(result["path"]).glob("vars/*.groovy")):
        kind = "infra"
        evidence.append("a Jenkins shared library (vars/*.groovy): build tooling, not an app")

    jenkins_deploys = bool(JENKINS_DEPLOY.search(jenkins_text))
    if kind in ("non-code", "infra", "test-automation"):
        deploy = "none"
    elif kind == "library":
        deploy = "none"
        evidence.append("published, not deployed")
    elif spinnaker:
        deploy = "spinnaker"
        evidence.append("Spinnaker pipeline files in the repo")
    elif jenkins_deploys:
        deploy = "jenkins"
        evidence.append("the Jenkinsfile runs a deploy command")
    elif kind == "service" and readme_says_spinnaker_deploys(readme_text(repo)):
        deploy = "spinnaker"
        evidence.append("the README says Spinnaker deploys it; the pipeline itself is not in the repo")
    else:
        deploy = "unknown"
        if kind == "service" and JENKINS_IMAGE.search(jenkins_text):
            evidence.append("the Jenkinsfile builds an image and does not deploy; a Spinnaker pipeline may exist only in the UI")
        elif not jenkins_text:
            evidence.append("no Jenkinsfile in the repo")

    result.update({"type": kind, "deploy": deploy, "evidence": evidence})
    return result


def main():
    if len(sys.argv) < 2 or sys.argv[1] in ("-h", "--help"):
        print(__doc__)
        sys.exit(0 if len(sys.argv) > 1 else 2)
    json.dump([classify(repo) for repo in sys.argv[1:]], sys.stdout, indent=2)
    sys.stdout.write("\n")


if __name__ == "__main__":
    main()
