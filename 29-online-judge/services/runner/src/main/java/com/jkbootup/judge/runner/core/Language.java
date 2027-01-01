package com.jkbootup.judge.runner.core;

import java.util.List;

/** How to compile and start each language. Every compile runs inside the same cage as the program: a source file is hostile input too. */
public enum Language {
    JAVA("Main.java") {
        public List<String> compile(String out) {
            // The compiler is a Java program as well; without the optimising tier it is finished before that tier would pay off.
            return List.of("java", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-XX:-UsePerfData", "-Xmx160m", "-Xss4m",
                    "-m", "jdk.compiler/com.sun.tools.javac.Main", "-proc:none", "-nowarn", "-encoding", "UTF-8", "-d", out, "Main.java");
        }

        public List<String> run(int memoryMb) {
            return List.of("java", "-XX:+UseSerialGC", "-XX:-UsePerfData", "-Xshare:auto", "-Xms16m", "-Xmx" + memoryMb + "m", "-Xss16m",
                    "-XX:MaxMetaspaceSize=48m", "-XX:ReservedCodeCacheSize=32m", "-XX:MaxDirectMemorySize=8m",
                    "-XX:+ExitOnOutOfMemoryError", "-XX:+DisplayVMOutputToStderr", "-cp", ".", "Main");
        }

        /** The heap gets the problem's whole limit; the virtual machine itself is not the contestant's fault. */
        public int residentLimitMb(int memoryMb) { return memoryMb + 96; }

        /** The virtual machine reserves gigabytes of addresses that it never touches, so an address limit would only stop it from starting. */
        public long addressSpaceKb(int memoryMb) { return UNLIMITED; }
    },
    PYTHON("main.py") {
        public List<String> compile(String out) {
            return List.of("python3", "-I", "-S", "-B", "-c", "compile(open('main.py', encoding='utf-8').read(), 'main.py', 'exec')");
        }

        public List<String> run(int memoryMb) { return List.of("python3", "-I", "-S", "-B", "main.py"); }
        public int residentLimitMb(int memoryMb) { return memoryMb + 8; }
        public long addressSpaceKb(int memoryMb) { return (memoryMb + 128) * 1024L; }
    };

    public static final long UNLIMITED = -1;
    private final String sourceFile;

    Language(String sourceFile) { this.sourceFile = sourceFile; }

    public String sourceFile() { return sourceFile; }
    public abstract List<String> compile(String out);
    public abstract List<String> run(int memoryMb);
    public abstract int residentLimitMb(int memoryMb);
    public abstract long addressSpaceKb(int memoryMb);
}
