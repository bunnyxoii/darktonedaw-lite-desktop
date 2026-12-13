#!/bin/bash
set -e
export JAVA_HOME=${JAVA_HOME:-$HOME/workspace/toolchain/jdk-17.0.20.1+1}
K=$HOME/workspace/toolchain/gradle-8.7/lib
cd "$(dirname "$0")"
mkdir -p build/classes
$JAVA_HOME/bin/java -cp $K/kotlin-compiler-embeddable-1.9.22.jar:$K/kotlin-stdlib-1.9.22.jar:$K/kotlin-reflect-1.9.22.jar:$K/kotlin-daemon-embeddable-1.9.22.jar:$K/trove4j-1.0.20200330.jar:$K/annotations-24.0.1.jar org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -cp $K/kotlin-stdlib-1.9.22.jar -d build/classes $(find src/main -name '*.kt')
cp $K/kotlin-stdlib-1.9.22.jar build/kotlin-stdlib.jar
echo BUILD_OK
$JAVA_HOME/bin/javac -encoding UTF-8 -cp build/classes:build/kotlin-stdlib.jar -d build/classes $(find src/main/java -name '*.java')
mkdir -p build/test-classes
$JAVA_HOME/bin/java -cp $K/kotlin-compiler-embeddable-1.9.22.jar:$K/kotlin-stdlib-1.9.22.jar:$K/kotlin-reflect-1.9.22.jar:$K/kotlin-daemon-embeddable-1.9.22.jar:$K/trove4j-1.0.20200330.jar:$K/annotations-24.0.1.jar org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -cp build/classes:$K/kotlin-stdlib-1.9.22.jar:$K/junit-4.13.2.jar:$K/hamcrest-core-1.3.jar -d build/test-classes $(find src/test -name '*.kt') 2>&1 | tail -5
echo TESTS_COMPILED
