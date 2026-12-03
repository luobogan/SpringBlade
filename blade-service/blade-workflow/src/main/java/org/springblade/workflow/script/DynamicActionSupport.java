package org.springblade.workflow.script;

import lombok.extern.slf4j.Slf4j;
import org.springblade.core.log.exception.ServiceException;
import org.springblade.workflow.spi.IWfCustomAction;
import org.springblade.workflow.constant.WorkflowConstant;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.JarURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * 自定义接口动作的在线 Java 编译与热加载支持（开发版）。
 *
 * <p>仅用于开发环境/管理员排障：源码存库，保存时用 JDK 编译器在内存中编译，
 * 由独立 ClassLoader 加载；执行器按类全名优先取热加载类。每次保存生成新 ClassLoader，
 * 旧版本不再被新请求引用后由 GC 回收。</p>
 *
 * <p>安全边界：仅流程管理员可用；源码大小、包名/类名、危险 API 静态拦截；
 * 编译后必须实现 {@link IWfCustomAction} 且提供无参构造。工程源码中的
 * {@code @RequiredArgsConstructor} 会降级为无参构造，final 依赖按类型从 Spring 容器解析，
 * 不执行任意构造逻辑。</p>
 */
@Slf4j
public final class DynamicActionSupport {

    private static final int MAX_SOURCE_LENGTH = 200000;
    private static final Pattern PACKAGE_PATTERN = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);
    private static final Pattern CLASS_PATTERN = Pattern.compile(
        "\\b(?:public\\s+)?(?:final\\s+)?class\\s+([A-Za-z_$][\\w$]*)");
    private static final List<String> BLOCKED_API = Arrays.asList(
        "system.exit", "runtime.getruntime", "processbuilder", "class.forname", "getclassloader",
        "thread.", "java.io.file", "java.nio.file", "java.net.", "javax.script", "groovy.",
        "reflect.", "org.springframework.jdbc", "javax.sql", "datasource"
    );
    private static final Pattern LOMBOK_IMPORT_PATTERN =
        Pattern.compile("(?m)^\\s*import\\s+(lombok\\.[\\w.]+)\\s*;");
    /** XSS 过滤器转义后残留的 HTML 实体 */
    private static final Pattern HTML_ENTITY = Pattern.compile("&(?:amp|lt|gt|quot|#\\d+);", Pattern.CASE_INSENSITIVE);
    private static final Pattern REQUIRED_FIELD_PATTERN = Pattern.compile(
        "(?m)^(?<indent>[ \\t]*)(?:private|protected|public)?[ \\t]*final[ \\t]+"
            + "(?<type>[A-Za-z_$][\\w$.]*(?:\\s*<[^;=]+>)?)[ \\t]+(?<name>[A-Za-z_$][\\w$]*)[ \\t]*(?:=|;)");
    private static final Pattern FINAL_FIELD_PREFIX_PATTERN =
        Pattern.compile("(?m)^([ \\t]*)(private|protected|public)?[ \\t]*final[ \\t]+");
    private static final Pattern LOGGER_FIELD_PATTERN = Pattern.compile(
        "(?m)^[ \\t]*(?:private|protected|public)?[ \\t]*(?:static[ \\t]+)?final[ \\t]+"
            + "(?:org\\.slf4j\\.)?Logger[ \\t]+[A-Za-z_$][\\w$]*");

    private static final Map<String, DynamicAction> ACTIONS = new ConcurrentHashMap<>();

    private DynamicActionSupport() {
    }

    /** 源码是否已在热加载缓存中。 */
    public static boolean hasClass(String className) {
        return className != null && ACTIONS.containsKey(className);
    }

    /**
     * 按类全名加载动作类：优先热加载类，未热加载过则回落工程 classpath。
     */
    public static Class<?> loadClass(String className) throws ClassNotFoundException {
        if (className == null || className.isBlank()) {
            throw new ClassNotFoundException("类全名为空");
        }
        DynamicAction action = ACTIONS.get(className);
        if (action != null) {
            return action.loader.loadLocalClass(className);
        }
        return Class.forName(className);
    }

    /** 快照当前热加载版本，用于保存失败时回滚。 */
    public static DynamicAction snapshot(String className) {
        return className == null ? null : ACTIONS.get(className);
    }

    /** 恢复热加载版本。null 表示卸载。 */
    public static void restore(String className, DynamicAction snapshot) {
        if (className == null) {
            return;
        }
        if (snapshot == null) {
            ACTIONS.remove(className);
        } else {
            ACTIONS.put(className, snapshot);
        }
    }

    /** 卸载热加载类，恢复使用工程 classpath 中的类。 */
    public static void uninstall(String className) {
        if (className != null) {
            ACTIONS.remove(className);
        }
    }

    /**
     * 编译 Java 源码并返回内存字节码（含内部类）。
     */
    public static CompiledSource compile(String expectedClassName, String sourceCode) {
        return compile(expectedClassName, sourceCode, DynamicActionSupport.class.getClassLoader());
    }

    /** 测试入口：可传入隔离 ClassLoader，验证 fat jar 下仅靠 ClassLoader 也能解析依赖。 */
    static CompiledSource compile(String expectedClassName, String sourceCode, ClassLoader classLoader) {
        if (expectedClassName == null || expectedClassName.isBlank()) {
            throw new ServiceException("接口动作类文件（类全名）不能为空");
        }
        if (sourceCode == null || sourceCode.isBlank()) {
            throw new ServiceException("Java 源码不能为空");
        }
        if (!expectedClassName.startsWith(WorkflowConstant.ACTION_CLASS_PACKAGE_PREFIX)) {
            throw new ServiceException("接口动作类必须位于 "
                + WorkflowConstant.ACTION_CLASS_PACKAGE_PREFIX + " 包下：" + expectedClassName);
        }
        // XSS 过滤器会把 && < > 转成 HTML 实体（源码里出现 &amp;&amp; 即已损坏），需把
        // /custom-action/** 加入 blade.xss.skip-url；这里给出明确原因，避免报成看不懂的「第N行」语法错误。
        if (HTML_ENTITY.matcher(sourceCode).find()) {
            throw new ServiceException("在线源码被 XSS 过滤器转义（如 && 变成 &amp;&amp;），无法编译。"
                + "请把 /custom-action/** 加入 Nacos blade.yaml 的 blade.xss.skip-url 后重试");
        }
        if (sourceCode.length() > MAX_SOURCE_LENGTH) {
            throw new ServiceException("Java 源码过长，最大允许 " + MAX_SOURCE_LENGTH + " 字符");
        }
        String lower = sourceCode.toLowerCase();
        for (String api : BLOCKED_API) {
            if (lower.contains(api)) {
                throw new ServiceException("在线源码包含禁止使用的 API：" + api);
            }
        }
        String declared = declaredClassName(sourceCode);
        if (!expectedClassName.equals(declared)) {
            throw new ServiceException("源码声明的类【" + declared + "】与接口动作类文件【"
                + expectedClassName + "】不一致");
        }

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new ServiceException("当前运行环境没有 JavaCompiler，请使用 JDK 运行后端服务");
        }
        // 工程源码（如 TravelFinanceLedgerAction）直接使用 @Slf4j / @RequiredArgsConstructor；
        // 运行期 fat jar 不含 Lombok，必须降级为普通 Java 后才能编译。
        String preparedSource = prepareSource(expectedClassName, sourceCode);

        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        String sourceHash = Integer.toHexString(sourceCode.hashCode());
        SourceJavaFileObject sourceFile = new SourceJavaFileObject(expectedClassName, preparedSource);
        try (StandardJavaFileManager standard = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8);
             MemoryFileManager fileManager = new MemoryFileManager(standard, classLoader)) {
            // 清空 javac  classpath：Spring Boot fat jar 的 java.class.path 只有启动 jar，
            // BOOT-INF/classes 与 BOOT-INF/lib 必须经 MemoryFileManager 从 ClassLoader 读取。
            List<String> options = Arrays.asList("-proc:none", "-encoding", "UTF-8", "--release", "17",
                "-classpath", "");
            boolean ok = compiler.getTask(null, fileManager, diagnostics, options, null,
                Collections.singletonList(sourceFile)).call();
            if (!ok) {
                throw new ServiceException("Java 源码编译失败：" + formatDiagnostics(diagnostics, preparedSource));
            }
            Map<String, byte[]> classes = new LinkedHashMap<>();
            fileManager.outputs.forEach((name, obj) -> classes.put(name, obj.bytes()));
            byte[] main = classes.get(expectedClassName);
            if (main == null || main.length == 0) {
                throw new ServiceException("编译未生成目标类：" + expectedClassName);
            }
            for (String name : classes.keySet()) {
                if (!name.equals(expectedClassName) && !name.startsWith(expectedClassName + "$")) {
                    throw new ServiceException("不允许生成额外类：" + name);
                }
            }
            return new CompiledSource(expectedClassName, sourceHash, sourceCode, classes, LocalDateTime.now());
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            throw new ServiceException("Java 源码编译异常：" + e.getMessage());
        }
    }

    /** 把工程源码中常用的 Lombok 注解降级成普通 Java，保留原始源码存库。 */
    private static String prepareSource(String className, String sourceCode) {
        boolean slf4j = sourceCode.contains("@Slf4j") || sourceCode.contains("@lombok.extern.slf4j.Slf4j");
        boolean requiredArgs = sourceCode.contains("@RequiredArgsConstructor")
            || sourceCode.contains("@lombok.RequiredArgsConstructor");
        String prepared = sourceCode;
        if (slf4j) {
            prepared = removeImport(prepared, "lombok.extern.slf4j.Slf4j");
            prepared = removeAnnotation(prepared, "Slf4j", "lombok.extern.slf4j.Slf4j");
        }
        List<FieldSpec> injectedFields = Collections.emptyList();
        if (requiredArgs) {
            prepared = removeImport(prepared, "lombok.RequiredArgsConstructor");
            prepared = removeAnnotation(prepared, "RequiredArgsConstructor", "lombok.RequiredArgsConstructor");
            injectedFields = findRequiredFields(prepared);
            prepared = FINAL_FIELD_PREFIX_PATTERN.matcher(prepared)
                .replaceAll(m -> m.group(1) + (m.group(2) == null ? "" : m.group(2)) + " ");
        }
        Matcher remainingLombok = LOMBOK_IMPORT_PATTERN.matcher(prepared);
        if (remainingLombok.find()) {
            throw new ServiceException("在线源码暂不支持 Lombok 注解：" + remainingLombok.group(1)
                + "，请改写为普通 Java");
        }
        if (!slf4j && injectedFields.isEmpty()) {
            return prepared;
        }
        return insertClassMembers(prepared, simpleName(className), slf4j, injectedFields);
    }

    private static String removeImport(String source, String fqcn) {
        return Pattern.compile("(?m)^\\s*import\\s+" + Pattern.quote(fqcn) + "\\s*;\\s*$")
            .matcher(source).replaceAll("");
    }

    private static String removeAnnotation(String source, String simpleName, String fqcn) {
        String names = Pattern.quote(fqcn) + "|" + Pattern.quote("lombok." + simpleName)
            + "|" + Pattern.quote(simpleName);
        return Pattern.compile("(?m)^[ \\t]*@(?:" + names + ")(?:\\([^)]*\\))?[ \\t]*\\r?$")
            .matcher(source).replaceAll("");
    }

    private static List<FieldSpec> findRequiredFields(String source) {
        List<FieldSpec> fields = new ArrayList<>();
        Matcher matcher = REQUIRED_FIELD_PATTERN.matcher(source);
        while (matcher.find()) {
            fields.add(new FieldSpec(matcher.group("type").trim(), matcher.group("name")));
        }
        return fields;
    }

    private static String insertClassMembers(String source, String simpleName, boolean addLogger,
                                             List<FieldSpec> injectedFields) {
        Matcher matcher = Pattern.compile("(class\\s+" + Pattern.quote(simpleName) + "\\b[^\\{]*)\\{")
            .matcher(source);
        if (!matcher.find()) {
            throw new ServiceException("源码中未找到类声明体：" + simpleName);
        }
        StringBuilder members = new StringBuilder();
        if (addLogger && !LOGGER_FIELD_PATTERN.matcher(source).find()) {
            members.append("\n    private static final org.slf4j.Logger log = ")
                .append("org.slf4j.LoggerFactory.getLogger(").append(simpleName).append(".class);\n");
        }
        boolean hasNoArgConstructor = Pattern.compile("\\b" + Pattern.quote(simpleName) + "\\s*\\(\\s*\\)")
            .matcher(source).find();
        if (!injectedFields.isEmpty() && !hasNoArgConstructor) {
            members.append("\n    public ").append(simpleName).append("() {\n");
            for (FieldSpec field : injectedFields) {
                members.append("        this.").append(field.name()).append(" = ")
                    .append("org.springblade.core.tool.utils.SpringUtil.getBean(")
                    .append(rawType(field.type())).append(".class);\n");
            }
            members.append("    }\n");
        }
        if (members.length() == 0) {
            return source;
        }
        return source.substring(0, matcher.end()) + members + source.substring(matcher.end());
    }

    private static String simpleName(String className) {
        int dot = className.lastIndexOf('.');
        return dot < 0 ? className : className.substring(dot + 1);
    }

    private static String rawType(String type) {
        int generic = type.indexOf('<');
        return (generic < 0 ? type : type.substring(0, generic)).trim();
    }

    /**
     * 安装热加载版本；返回的快照用于保存失败时回滚。
     */
    public static DynamicAction install(CompiledSource compiled) {
        DynamicAction previous = ACTIONS.get(compiled.className());
        try {
            DynamicActionClassLoader loader = new DynamicActionClassLoader(
                compiled.classes(), DynamicActionSupport.class.getClassLoader());
            Class<?> clazz = loader.loadLocalClass(compiled.className());
            if (!IWfCustomAction.class.isAssignableFrom(clazz)) {
                throw new ServiceException("接口动作类必须实现 IWfCustomAction：" + compiled.className());
            }
            clazz.getDeclaredConstructor();
            ACTIONS.put(compiled.className(),
                new DynamicAction(compiled.className(), compiled.sourceHash(), compiled.sourceCode(), loader));
            log.info("[dynamic-action] 热加载成功. className={}, hash={}, classes={}",
                compiled.className(), compiled.sourceHash(), compiled.classes().size());
            return previous;
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            throw new ServiceException("热加载失败：" + e.getMessage());
        }
    }

    private static String declaredClassName(String sourceCode) {
        Matcher packageMatcher = PACKAGE_PATTERN.matcher(sourceCode);
        String packageName = packageMatcher.find() ? packageMatcher.group(1) : "";
        Matcher classMatcher = CLASS_PATTERN.matcher(sourceCode);
        if (!classMatcher.find()) {
            throw new ServiceException("源码中未找到 class 声明");
        }
        String simpleName = classMatcher.group(1);
        return packageName.isEmpty() ? simpleName : packageName + "." + simpleName;
    }

    /** 汇总编译错误；同一行的多条诊断合并，并附上该行源码，便于在线编辑时直接定位。 */
    private static String formatDiagnostics(DiagnosticCollector<JavaFileObject> diagnostics, String source) {
        String[] lines = source == null ? new String[0] : source.split("\n", -1);
        Map<Long, List<String>> byLine = new LinkedHashMap<>();
        for (Diagnostic<? extends JavaFileObject> d : diagnostics.getDiagnostics()) {
            byLine.computeIfAbsent(d.getLineNumber(), k -> new ArrayList<>())
                .add(d.getMessage(null) + "（第" + d.getColumnNumber() + "列）");
        }
        StringBuilder sb = new StringBuilder();
        byLine.forEach((line, msgs) -> {
            if (sb.length() > 0) {
                sb.append("；");
            }
            sb.append("第").append(line).append("行: ").append(String.join("，", msgs));
            int idx = line == null ? -1 : line.intValue() - 1;
            if (idx >= 0 && idx < lines.length) {
                sb.append(" ← ").append(lines[idx].trim());
            }
        });
        return sb.length() == 0 ? "未知编译错误" : sb.toString();
    }

    /** Lombok {@code @RequiredArgsConstructor} 需要注入的字段。 */
    private record FieldSpec(String type, String name) {
    }

    /** 编译产物。 */
    public record CompiledSource(String className, String sourceHash, String sourceCode,
                                 Map<String, byte[]> classes, LocalDateTime compiledAt) {
    }

    /** 当前热加载版本。 */
    public record DynamicAction(String className, String sourceHash, String sourceCode,
                                DynamicActionClassLoader loader) {
        Class<?> loadLocalClass(String name) throws ClassNotFoundException {
            return loader.loadLocalClass(name);
        }
    }

    /** 内存源码 JavaFileObject。 */
    private static final class SourceJavaFileObject extends SimpleJavaFileObject {
        private final String source;

        private SourceJavaFileObject(String className, String source) {
            super(URI.create("string:///" + className.replace('.', '/') + Kind.SOURCE.extension), Kind.SOURCE);
            this.source = source;
        }

        @Override
        public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return source;
        }
    }

    /** 内存 CLASS JavaFileObject，同时作为编译输出和 ClassLoader 类输入。 */
    private static final class MemoryJavaFileObject extends SimpleJavaFileObject {
        private final String className;
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        private MemoryJavaFileObject(String className, Kind kind) {
            super(URI.create("mem:///" + className.replace('.', '/') + kind.extension), kind);
            this.className = className;
        }

        private String className() {
            return className;
        }

        private byte[] bytes() {
            return out.toByteArray();
        }

        @Override
        public OutputStream openOutputStream() {
            return out;
        }

        @Override
        public InputStream openInputStream() {
            return new ByteArrayInputStream(bytes());
        }
    }

    /** 把当前工程 classpath 中的 class 暴露给 javac，避免 fat jar 嵌套依赖导致找不到接口。 */
    private static final class MemoryFileManager extends ForwardingJavaFileManager<StandardJavaFileManager> {
        private final ClassLoader classLoader;
        private final Map<String, MemoryJavaFileObject> outputs = new LinkedHashMap<>();

        private MemoryFileManager(StandardJavaFileManager fileManager, ClassLoader classLoader) {
            super(fileManager);
            this.classLoader = classLoader;
        }

        @Override
        public JavaFileObject getJavaFileForOutput(Location location, String className,
                                                   JavaFileObject.Kind kind, FileObject sibling) {
            MemoryJavaFileObject obj = new MemoryJavaFileObject(className, kind);
            outputs.put(className, obj);
            return obj;
        }

        @Override
        public JavaFileObject getJavaFileForInput(Location location, String className,
                                                  JavaFileObject.Kind kind) throws IOException {
            JavaFileObject found = super.getJavaFileForInput(location, className, kind);
            if (found != null) {
                return found;
            }
            if (kind == JavaFileObject.Kind.CLASS && location == StandardLocation.CLASS_PATH) {
                InputStream in = classLoader.getResourceAsStream(className.replace('.', '/') + ".class");
                if (in != null) {
                    byte[] bytes;
                    try (in) {
                        bytes = in.readAllBytes();
                    }
                    MemoryJavaFileObject obj = new MemoryJavaFileObject(className, kind);
                    obj.out.write(bytes);
                    return obj;
                }
            }
            return null;
        }

        /** javac 解析 import 时会先列包；fat jar 的类必须通过 ClassLoader 暴露出来。 */
        @Override
        public Iterable<JavaFileObject> list(Location location, String packageName,
                                             Set<JavaFileObject.Kind> kinds, boolean recurse) throws IOException {
            if (location == StandardLocation.CLASS_PATH && kinds.contains(JavaFileObject.Kind.CLASS)
                && !packageName.isEmpty()) {
                List<JavaFileObject> found = new ArrayList<>();
                Set<String> seen = new LinkedHashSet<>();
                String path = packageName.replace('.', '/') + "/";
                Enumeration<URL> resources = classLoader.getResources(path);
                while (resources.hasMoreElements()) {
                    URL url = resources.nextElement();
                    if ("file".equals(url.getProtocol())) {
                        listDirectory(url, packageName, recurse, found, seen);
                    } else if ("jar".equals(url.getProtocol())) {
                        listJar(url, packageName, path, recurse, found, seen);
                    }
                }
                return found;
            }
            return super.list(location, packageName, kinds, recurse);
        }

        private void listDirectory(URL url, String packageName, boolean recurse, List<JavaFileObject> found,
                                   Set<String> seen) throws IOException {
            Path root;
            try {
                root = Paths.get(url.toURI());
            } catch (URISyntaxException e) {
                throw new IOException(e);
            }
            if (!Files.isDirectory(root)) {
                return;
            }
            try (Stream<Path> stream = Files.walk(root, recurse ? Integer.MAX_VALUE : 1)) {
                for (Path file : (Iterable<Path>) stream::iterator) {
                    if (!Files.isRegularFile(file) || !file.getFileName().toString().endsWith(".class")) {
                        continue;
                    }
                    String relative = root.relativize(file).toString().replace(File.separatorChar, '.');
                    addClass(qualified(packageName, stripExtension(relative)), found, seen);
                }
            }
        }

        private void listJar(URL url, String packageName, String path, boolean recurse,
                             List<JavaFileObject> found, Set<String> seen) throws IOException {
            URLConnection connection = url.openConnection();
            if (!(connection instanceof JarURLConnection jarConnection)) {
                return;
            }
            // 不关闭 JarFile：连接由 ClassLoader/JVM 缓存，关闭会影响正在运行的应用。
            Enumeration<JarEntry> entries = jarConnection.getJarFile().entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || !name.endsWith(".class")) {
                    continue;
                }
                int index = name.lastIndexOf(path);
                if (index < 0) {
                    continue;
                }
                String relative = name.substring(index + path.length());
                if (!recurse && relative.contains("/")) {
                    continue;
                }
                addClass(qualified(packageName, stripExtension(relative.replace('/', '.'))), found, seen);
            }
        }

        private void addClass(String className, List<JavaFileObject> found, Set<String> seen) throws IOException {
            if (className == null || className.isEmpty() || className.contains("/")
                || className.endsWith(".package-info") || "module-info".equals(className)
                || !seen.add(className)) {
                return;
            }
            InputStream in = classLoader.getResourceAsStream(className.replace('.', '/') + ".class");
            if (in == null) {
                return;
            }
            byte[] bytes;
            try (in) {
                bytes = in.readAllBytes();
            }
            MemoryJavaFileObject obj = new MemoryJavaFileObject(className, JavaFileObject.Kind.CLASS);
            obj.out.write(bytes);
            found.add(obj);
        }

        private String qualified(String packageName, String simpleName) {
            return packageName.isEmpty() ? simpleName : packageName + "." + simpleName;
        }

        private String stripExtension(String name) {
            return name.endsWith(".class") ? name.substring(0, name.length() - ".class".length()) : name;
        }

        @Override
        public String inferBinaryName(Location location, JavaFileObject file) {
            if (file instanceof MemoryJavaFileObject memory) {
                return memory.className();
            }
            return super.inferBinaryName(location, file);
        }

        @Override
        public boolean isSameFile(FileObject a, FileObject b) {
            if (a instanceof MemoryJavaFileObject && b instanceof MemoryJavaFileObject) {
                return a.toUri().equals(b.toUri());
            }
            return super.isSameFile(a, b);
        }
    }

    /** 按内存字节码加载动作类的独立 ClassLoader。 */
    public static final class DynamicActionClassLoader extends ClassLoader {
        private final Map<String, byte[]> classes;

        private DynamicActionClassLoader(Map<String, byte[]> classes, ClassLoader parent) {
            super(parent);
            this.classes = new LinkedHashMap<>(classes);
        }

        private Class<?> loadLocalClass(String name) throws ClassNotFoundException {
            Class<?> loaded = findLoadedClass(name);
            if (loaded != null) {
                return loaded;
            }
            byte[] bytes = classes.get(name);
            if (bytes == null) {
                throw new ClassNotFoundException(name);
            }
            return defineClass(name, bytes, 0, bytes.length);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (classes.containsKey(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    loaded = loadLocalClass(name);
                }
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
            return super.loadClass(name, resolve);
        }
    }
}
