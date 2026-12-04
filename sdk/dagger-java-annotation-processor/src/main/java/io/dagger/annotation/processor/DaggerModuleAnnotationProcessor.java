package io.dagger.annotation.processor;

import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.javadoc.Javadoc;
import com.github.javaparser.javadoc.JavadocBlockTag;
import com.github.javaparser.javadoc.JavadocBlockTag.Type;
import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeSpec;
import io.dagger.client.ModuleDispatcher;
import io.dagger.client.modules.core.JsonConverter;
import io.dagger.module.annotation.Check;
import io.dagger.module.annotation.Collection;
import io.dagger.module.annotation.Default;
import io.dagger.module.annotation.DefaultPath;
import io.dagger.module.annotation.Delta;
import io.dagger.module.annotation.Enum;
import io.dagger.module.annotation.Function;
import io.dagger.module.annotation.Generate;
import io.dagger.module.annotation.Get;
import io.dagger.module.annotation.Ignore;
import io.dagger.module.annotation.Keys;
import io.dagger.module.annotation.Module;
import io.dagger.module.annotation.Object;
import io.dagger.module.annotation.Up;
import io.dagger.module.info.EnumInfo;
import io.dagger.module.info.EnumValueInfo;
import io.dagger.module.info.FieldInfo;
import io.dagger.module.info.FunctionInfo;
import io.dagger.module.info.ModuleInfo;
import io.dagger.module.info.ObjectInfo;
import io.dagger.module.info.ParameterInfo;
import io.dagger.module.info.TypeInfo;
import java.io.IOException;
import java.io.Writer;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.Processor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedSourceVersion;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.Elements;
import javax.tools.FileObject;
import javax.tools.StandardLocation;

@SupportedAnnotationTypes({
  "io.dagger.module.annotation.Module",
  "io.dagger.module.annotation.Object",
  "io.dagger.module.annotation.Enum",
  "io.dagger.module.annotation.Function",
  "io.dagger.module.annotation.Check",
  "io.dagger.module.annotation.Generate",
  "io.dagger.module.annotation.Optional",
  "io.dagger.module.annotation.Default",
  "io.dagger.module.annotation.DefaultPath"
})
@SupportedSourceVersion(SourceVersion.RELEASE_17)
@AutoService(Processor.class)
public class DaggerModuleAnnotationProcessor extends AbstractProcessor {

  private Elements elementUtils;

  @Override
  public synchronized void init(ProcessingEnvironment processingEnv) {
    super.init(processingEnv);
    this.elementUtils = processingEnv.getElementUtils(); // Récupération d'Elements
  }

  ModuleInfo generateModuleInfo(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
    String moduleName = System.getenv("_DAGGER_JAVA_SDK_MODULE_NAME");

    String moduleDescription = null;
    Set<ObjectInfo> annotatedObjects = new HashSet<>();
    boolean hasModuleAnnotation = false;

    Map<String, EnumInfo> enumInfos = new HashMap<>();

    for (TypeElement annotation : annotations) {
      for (Element element : roundEnv.getElementsAnnotatedWith(annotation)) {
        switch (element.getKind()) {
          case ENUM -> {
            if (element.getAnnotation(Enum.class) != null) {
              String qName = ((TypeElement) element).getQualifiedName().toString();
              if (!enumInfos.containsKey(qName)) {
                enumInfos.put(
                    qName,
                    new EnumInfo(
                        element.getSimpleName().toString(),
                        parseJavaDocDescription(element),
                        element.getEnclosedElements().stream()
                            .filter(elt -> elt.getKind() == ElementKind.ENUM_CONSTANT)
                            .map(
                                elt ->
                                    new EnumValueInfo(
                                        elt.getSimpleName().toString(),
                                        parseJavaDocDescription(elt)))
                            .toArray(EnumValueInfo[]::new)));
              }
            }
          }
          case PACKAGE -> {
            if (hasModuleAnnotation) {
              throw new IllegalStateException("Only one @Module annotation is allowed");
            }
            hasModuleAnnotation = true;
            moduleDescription = parseModuleDescription(element);
          }
          case CLASS, RECORD -> {
            TypeElement typeElement = (TypeElement) element;
            String qName = typeElement.getQualifiedName().toString();
            String name = typeElement.getAnnotation(Object.class).value();
            if (name.isEmpty()) {
              name = typeElement.getSimpleName().toString();
            }

            boolean mainObject = areSimilar(name, moduleName);
            boolean collection = typeElement.getAnnotation(Collection.class) != null;

            if (!element.getModifiers().contains(Modifier.PUBLIC)) {
              throw new RuntimeException(
                  "The class %s must be public if annotated with @Object".formatted(qName));
            }

            boolean hasDefaultConstructor =
                typeElement.getEnclosedElements().stream()
                        .filter(elt -> elt.getKind() == ElementKind.CONSTRUCTOR)
                        .map(ExecutableElement.class::cast)
                        .filter(constructor -> constructor.getModifiers().contains(Modifier.PUBLIC))
                        .anyMatch(constructor -> constructor.getParameters().isEmpty())
                    || typeElement.getEnclosedElements().stream()
                        .noneMatch(elt -> elt.getKind() == ElementKind.CONSTRUCTOR);

            boolean kotlin =
                typeElement.getAnnotationMirrors().stream()
                    .anyMatch(
                        a ->
                            ((TypeElement) a.getAnnotationType().asElement())
                                .getQualifiedName()
                                .contentEquals("kotlin.Metadata"));
            Set<String> getters =
                kotlin
                    ? typeElement.getEnclosedElements().stream()
                        .filter(elt -> elt.getKind() == ElementKind.METHOD)
                        .filter(elt -> elt.getModifiers().contains(Modifier.PUBLIC))
                        .filter(elt -> ((ExecutableElement) elt).getParameters().isEmpty())
                        .map(elt -> elt.getSimpleName().toString())
                        .collect(Collectors.toSet())
                    : Set.of();

            Optional<FunctionInfo> constructorInfo = Optional.empty();
            if (mainObject) {
              List<? extends Element> constructorDefs =
                  typeElement.getEnclosedElements().stream()
                      .filter(elt -> elt.getKind() == ElementKind.CONSTRUCTOR)
                      .filter(elt -> !((ExecutableElement) elt).getParameters().isEmpty())
                      .toList();
              if (constructorDefs.size() == 1) {
                Element elt = constructorDefs.get(0);
                constructorInfo =
                    Optional.of(
                        new FunctionInfo(
                            "<init>",
                            "",
                            parseFunctionDescription(elt),
                            "",
                            new TypeInfo(
                                ((ExecutableElement) elt).getReturnType().toString(),
                                ((ExecutableElement) elt).getReturnType().getKind().name()),
                            parseParameters((ExecutableElement) elt).toArray(new ParameterInfo[0]),
                            false, // constructors are never checks
                            false, // constructors are never generators
                            false, // constructors are never up services
                            false, // constructors are never collection lookups
                            false)); // constructors are never suspend functions
              } else if (constructorDefs.size() > 1) {
                // There's more than one non-empty constructor, but Dagger only supports to expose a
                // single one
                throw new RuntimeException(
                    "The class %s must have a single non-empty constructor".formatted(qName));
              }
            }

            List<FieldInfo> fieldInfoInfos =
                typeElement.getEnclosedElements().stream()
                    .filter(elt -> elt.getKind() == ElementKind.FIELD)
                    .filter(elt -> !elt.getModifiers().contains(Modifier.TRANSIENT))
                    .filter(elt -> !elt.getModifiers().contains(Modifier.STATIC))
                    .filter(elt -> kotlin || !elt.getModifiers().contains(Modifier.FINAL))
                    .filter(
                        elt ->
                            elt.getModifiers().contains(Modifier.PUBLIC)
                                || elt.getAnnotation(Function.class) != null
                                || elt.getAnnotation(Keys.class) != null
                                || elt.getAnnotation(Delta.class) != null
                                || hasGetter(getters, elt.getSimpleName().toString()))
                    .map(
                        elt -> {
                          String fieldName = elt.getSimpleName().toString();
                          TypeMirror tm = elt.asType();
                          TypeKind tk = tm.getKind();
                          FieldInfo f =
                              new FieldInfo(
                                  fieldName,
                                  parseSimpleDescription(elt),
                                  new TypeInfo(typeName(tm), tk.name()),
                                  collection && elt.getAnnotation(Keys.class) != null,
                                  collection && elt.getAnnotation(Delta.class) != null,
                                  kotlin && hasSetter(typeElement, fieldName, tm));
                          return f;
                        })
                    .toList();
            // JSON-B leaves final fields unset, so a Kotlin object whose val properties a
            // constructor takes is rebuilt through that constructor.
            Set<String> fieldNames =
                fieldInfoInfos.stream().map(FieldInfo::name).collect(Collectors.toSet());
            Optional<ParameterInfo[]> fieldsConstructor =
                typeElement.getEnclosedElements().stream()
                    .filter(elt -> kotlin && elt.getKind() == ElementKind.CONSTRUCTOR)
                    .map(ExecutableElement.class::cast)
                    .filter(constructor -> constructor.getModifiers().contains(Modifier.PUBLIC))
                    .filter(constructor -> !constructor.getParameters().isEmpty())
                    .filter(
                        constructor ->
                            constructor.getParameters().stream()
                                .allMatch(p -> fieldNames.contains(p.getSimpleName().toString())))
                    .max(Comparator.comparingInt(constructor -> constructor.getParameters().size()))
                    .map(constructor -> parseParameters(constructor).toArray(new ParameterInfo[0]));
            if (!hasDefaultConstructor && fieldsConstructor.isEmpty()) {
              String javaRule =
                  "The class %s must have a public no-argument constructor that calls super()";
              String kotlinRule =
                  "The class %s must have a public no-argument constructor, or a public"
                      + " constructor whose parameters are all public val or var properties";
              throw new RuntimeException((kotlin ? kotlinRule : javaRule).formatted(qName));
            }
            List<FunctionInfo> functionInfos =
                typeElement.getEnclosedElements().stream()
                    .filter(elt -> elt.getKind() == ElementKind.METHOD)
                    .filter(elt -> elt.getAnnotation(Function.class) != null)
                    .map(
                        elt -> {
                          Function moduleFunction = elt.getAnnotation(Function.class);
                          String fName = moduleFunction.value();
                          String fqName = elt.getSimpleName().toString();
                          if (fName.isEmpty()) {
                            fName = fqName;
                          }
                          if (!elt.getModifiers().contains(Modifier.PUBLIC)) {
                            throw new RuntimeException(
                                "The method %s#%s must be public if annotated with @Function"
                                    .formatted(qName, fqName));
                          }

                          List<ParameterInfo> parameterInfos =
                              parseParameters((ExecutableElement) elt);

                          TypeMirror tm = ((ExecutableElement) elt).getReturnType();
                          // kapt compiles a suspend function to one that returns Object and takes a
                          // Continuation of its boxed result last.
                          var params = ((ExecutableElement) elt).getParameters();
                          boolean suspend = isSuspend((ExecutableElement) elt);
                          if (suspend) {
                            tm =
                                ((DeclaredType) params.get(params.size() - 1).asType())
                                    .getTypeArguments()
                                    .get(0);
                            if (tm instanceof WildcardType wt && wt.getSuperBound() != null) {
                              tm = wt.getSuperBound();
                            }
                            tm = unboxed(tm);
                          }
                          TypeKind tk = tm.getKind();
                          TypeInfo returnType =
                              typeName(tm).equals("kotlin.Unit")
                                  ? new TypeInfo("void", TypeKind.VOID.name())
                                  : new TypeInfo(typeName(tm), tk.name());
                          boolean isCheck = elt.getAnnotation(Check.class) != null;
                          boolean isGenerate = elt.getAnnotation(Generate.class) != null;
                          boolean isUp = elt.getAnnotation(Up.class) != null;
                          boolean isGet = collection && elt.getAnnotation(Get.class) != null;
                          FunctionInfo functionInfo =
                              new FunctionInfo(
                                  fName,
                                  fqName,
                                  parseFunctionDescription(elt),
                                  moduleFunction.cache(),
                                  returnType,
                                  parameterInfos.toArray(new ParameterInfo[parameterInfos.size()]),
                                  isCheck,
                                  isGenerate,
                                  isUp,
                                  isGet,
                                  suspend);
                          return functionInfo;
                        })
                    .toList();
            // A collection without a get function fails to load, and the engine's error names
            // neither the method marked @Get nor the missing @Function.
            if (collection
                && functionInfos.stream().noneMatch(f -> f.isGet() || f.name().equals("get"))) {
              for (Element elt : typeElement.getEnclosedElements()) {
                if (elt.getKind() == ElementKind.METHOD && elt.getAnnotation(Get.class) != null) {
                  throw new RuntimeException(
                      ("Method '%s' of '%s' is marked @Get but not @Function. Add @Function: a"
                              + " collection's get function must be exposed.")
                          .formatted(elt.getSimpleName(), name));
                }
              }
            }
            annotatedObjects.add(
                new ObjectInfo(
                    name,
                    qName,
                    parseObjectDescription(typeElement),
                    fieldInfoInfos.toArray(new FieldInfo[fieldInfoInfos.size()]),
                    functionInfos.toArray(new FunctionInfo[functionInfos.size()]),
                    constructorInfo,
                    fieldsConstructor,
                    collection));
          }
        }
      }
    }

    // Ensure only one single enum is defined with a specific name
    Set<String> enumSimpleNames = new HashSet<>();
    for (var enumQualifiedName : enumInfos.keySet()) {
      String simpleName = enumQualifiedName.substring(enumQualifiedName.lastIndexOf('.') + 1);
      if (enumSimpleNames.contains(simpleName)) {
        throw new RuntimeException(
            "The enum %s has already been registered via %s"
                .formatted(simpleName, enumQualifiedName));
      }
      enumSimpleNames.add(simpleName);
    }

    // ObjectInfo hashes its arrays by identity, so the set's order changes from run to run.
    return new ModuleInfo(
        moduleDescription,
        annotatedObjects.stream()
            .sorted(Comparator.comparing(ObjectInfo::qualifiedName))
            .toArray(ObjectInfo[]::new),
        enumInfos);
  }

  private List<ParameterInfo> parseParameters(ExecutableElement elt) {
    var params = elt.getParameters();
    if (isSuspend(elt)) {
      params = params.subList(0, params.size() - 1);
    }
    Set<String> kotlinDefaults = kotlinDefaults(elt, params);
    // kotlinc passes the defaults of a function's first 32 parameters in one int.
    if (!kotlinDefaults.isEmpty() && params.size() > 32) {
      throw new RuntimeException(
          ("The method %s#%s has default values and more than 32 parameters, which the Java SDK"
                  + " does not support.")
              .formatted(elt.getEnclosingElement(), elt.getSimpleName()));
    }
    return params.stream()
        .filter(param -> !param.asType().toString().equals("io.dagger.client.modules.core.Core"))
        .map(
            param -> {
              TypeMirror tm = param.asType();
              TypeKind tk = tm.getKind();

              boolean isOptional = false;
              var optionalType =
                  processingEnv.getElementUtils().getTypeElement(Optional.class.getName()).asType();
              if (tm instanceof DeclaredType dt
                  && processingEnv.getTypeUtils().isSameType(dt.asElement().asType(), optionalType)
                  && !dt.getTypeArguments().isEmpty()) {
                isOptional = true;
                tm = dt.getTypeArguments().get(0);
                tk = tm.getKind();
              }

              Default defaultAnnotation = param.getAnnotation(Default.class);
              var hasDefaultAnnotation = defaultAnnotation != null;

              DefaultPath defaultPathAnnotation = param.getAnnotation(DefaultPath.class);
              var hasDefaultPathAnnotation = defaultPathAnnotation != null;

              if (hasDefaultPathAnnotation
                  && !Set.of(
                          "io.dagger.client.modules.core.Directory",
                          "io.dagger.client.modules.core.File",
                          "io.dagger.client.modules.core.GitRepository",
                          "io.dagger.client.modules.core.GitRef")
                      .contains(typeName(tm))) {
                throw new IllegalArgumentException(
                    "Parameter "
                        + param.getSimpleName()
                        + " cannot have @DefaultPath annotation if it is not a Directory/File or GitRepository/GitRef type");
              }

              if (hasDefaultAnnotation && hasDefaultPathAnnotation) {
                throw new IllegalArgumentException(
                    "Parameter "
                        + param.getSimpleName()
                        + " cannot have both @Default and @DefaultPath annotations");
              }

              String defaultValue =
                  hasDefaultAnnotation
                      ? quoteIfString(defaultAnnotation.value(), typeName(tm))
                      : null;

              String defaultPath = hasDefaultPathAnnotation ? defaultPathAnnotation.value() : null;

              Ignore ignoreAnnotation = param.getAnnotation(Ignore.class);
              var hasIgnoreAnnotation = ignoreAnnotation != null;
              if (hasIgnoreAnnotation
                  && !typeName(tm).equals("io.dagger.client.modules.core.Directory")) {
                throw new IllegalArgumentException(
                    "Parameter "
                        + param.getSimpleName()
                        + " cannot have @Ignore annotation if it is not a Directory");
              }

              String[] ignoreValue = hasIgnoreAnnotation ? ignoreAnnotation.value() : null;

              String paramName = param.getSimpleName().toString();
              return new ParameterInfo(
                  paramName,
                  parseParameterDescription(elt, paramName),
                  new TypeInfo(typeName(tm), tk.name()),
                  isOptional,
                  !isOptional && isNullable(param),
                  kotlinDefaults.contains(paramName) && !hasDefaultAnnotation,
                  Optional.ofNullable(defaultValue),
                  Optional.ofNullable(defaultPath),
                  Optional.ofNullable(ignoreValue));
            })
        .toList();
  }

  /** Kotlin names the getter of a property {@code isX} after the property itself. */
  private static boolean hasGetter(Set<String> getters, String field) {
    return getters.contains("get" + Character.toUpperCase(field.charAt(0)) + field.substring(1))
        || (field.startsWith("is") && getters.contains(field));
  }

  /**
   * The parameters of a Kotlin function that declare a default value, which kapt's stubs drop: read
   * from the class's @kotlin.Metadata, by reflection, so that a Java module needs no
   * kotlin-metadata-jvm. Constructors are left out.
   */
  private Set<String> kotlinDefaults(
      ExecutableElement elt, List<? extends VariableElement> params) {
    var metadata =
        elt.getEnclosingElement().getAnnotationMirrors().stream()
            .filter(
                a ->
                    ((TypeElement) a.getAnnotationType().asElement())
                        .getQualifiedName()
                        .contentEquals("kotlin.Metadata"))
            .findFirst();
    if (elt.getKind() != ElementKind.METHOD || metadata.isEmpty()) {
      return Set.of();
    }
    Map<String, java.lang.Object> values = new HashMap<>();
    elementUtils
        .getElementValuesWithDefaults(metadata.get())
        .forEach((name, value) -> values.put(name.getSimpleName().toString(), value.getValue()));
    if (annotationValues(values.get("d1")).isEmpty()) {
      return Set.of();
    }
    List<String> names = params.stream().map(p -> p.getSimpleName().toString()).toList();
    try {
      java.lang.Object header =
          Class.forName("kotlin.metadata.jvm.JvmMetadataUtil")
              .getMethod(
                  "Metadata",
                  Integer.class,
                  int[].class,
                  String[].class,
                  String[].class,
                  String.class,
                  String.class,
                  Integer.class)
              .invoke(
                  null,
                  values.get("k"),
                  annotationValues(values.get("mv")).stream().mapToInt(v -> (Integer) v).toArray(),
                  annotationValues(values.get("d1")).toArray(String[]::new),
                  annotationValues(values.get("d2")).toArray(String[]::new),
                  values.get("xs"),
                  values.get("pn"),
                  values.get("xi"));
      java.lang.Object read =
          Class.forName("kotlin.metadata.jvm.KotlinClassMetadata")
              .getMethod("readLenient", Class.forName("kotlin.Metadata"))
              .invoke(null, header);
      if (!read.getClass().getName().equals("kotlin.metadata.jvm.KotlinClassMetadata$Class")) {
        return Set.of();
      }
      var declaresDefault =
          Class.forName("kotlin.metadata.Attributes")
              .getMethod(
                  "getDeclaresDefaultValue", Class.forName("kotlin.metadata.KmValueParameter"));
      for (java.lang.Object function : (List<?>) call(call(read, "getKmClass"), "getFunctions")) {
        List<String> parameterNames = new ArrayList<>();
        Set<String> defaults = new HashSet<>();
        for (java.lang.Object parameter : (List<?>) call(function, "getValueParameters")) {
          parameterNames.add((String) call(parameter, "getName"));
          if ((Boolean) declaresDefault.invoke(null, parameter)) {
            defaults.add((String) call(parameter, "getName"));
          }
        }
        if (call(function, "getName").equals(elt.getSimpleName().toString())
            && parameterNames.equals(names)) {
          return defaults;
        }
      }
      return Set.of();
    } catch (ReflectiveOperationException e) {
      throw new RuntimeException(
          ("Reading the Kotlin metadata of %s failed. It needs"
                  + " org.jetbrains.kotlin:kotlin-metadata-jvm on the annotation processor path, or"
                  + " its API changed.")
              .formatted(elt.getEnclosingElement()),
          e);
    }
  }

  private static List<java.lang.Object> annotationValues(java.lang.Object list) {
    return ((List<?>) list).stream().map(v -> ((AnnotationValue) v).getValue()).toList();
  }

  private static java.lang.Object call(java.lang.Object target, String getter)
      throws ReflectiveOperationException {
    return target.getClass().getMethod(getter).invoke(target);
  }

  private static boolean isSuspend(ExecutableElement elt) {
    var params = elt.getParameters();
    return elt.getKind() == ElementKind.METHOD
        && !params.isEmpty()
        && typeName(params.get(params.size() - 1).asType())
            .startsWith("kotlin.coroutines.Continuation<");
  }

  private TypeMirror unboxed(TypeMirror tm) {
    try {
      return processingEnv.getTypeUtils().unboxedType(tm);
    } catch (IllegalArgumentException e) {
      return tm;
    }
  }

  private static boolean hasSetter(TypeElement typeElement, String field, TypeMirror type) {
    return typeElement.getEnclosedElements().stream()
        .filter(elt -> elt.getKind() == ElementKind.METHOD)
        .filter(elt -> elt.getModifiers().contains(Modifier.PUBLIC))
        .filter(elt -> elt.getSimpleName().contentEquals(setter(field)))
        .map(elt -> ((ExecutableElement) elt).getParameters())
        .anyMatch(
            params ->
                params.size() == 1 && typeName(params.get(0).asType()).equals(typeName(type)));
  }

  /** Kotlin names the setter of a property {@code isX} {@code setX}. */
  private static String setter(String field) {
    if (field.length() > 2 && field.startsWith("is") && Character.isUpperCase(field.charAt(2))) {
      return "set" + field.substring(2);
    }
    return "set" + Character.toUpperCase(field.charAt(0)) + field.substring(1);
  }

  /**
   * Matched by simple name, so that kapt's {@code org.jetbrains.annotations.Nullable} and the Java
   * ones count, on the declaration or, such as JSpecify's, on its type.
   */
  private static boolean isNullable(VariableElement param) {
    return Stream.concat(
            param.getAnnotationMirrors().stream(), param.asType().getAnnotationMirrors().stream())
        .anyMatch(a -> a.getAnnotationType().asElement().getSimpleName().contentEquals("Nullable"));
  }

  private static final Pattern TYPE_ANNOTATION = Pattern.compile("@[\\w$.]+(\\([^)]*\\))?\\s+");

  /**
   * javac writes a type-use annotation into the type's name: {@code java.lang.@Nullable String},
   * and {@code java.lang.String @Nullable []} for an array.
   */
  static String typeName(TypeMirror tm) {
    return TYPE_ANNOTATION.matcher(tm.toString()).replaceAll("").replace(" [", "[");
  }

  static String quoteIfString(String value, String type) {
    if (value == null) {
      return null;
    }
    if (type.equals(String.class.getName())
        && !value.equals("null")
        && (!value.startsWith("\"") && !value.endsWith("\"")
            || !value.startsWith("'") && !value.endsWith("'"))) {
      return "\"" + value.replaceAll("\"", "\\\\\"") + "\"";
    }
    return value;
  }

  static JavaFile generate(ModuleInfo moduleInfo) {
    ClassName jsonClass = DaggerType.JSON_CLASS;
    Map<String, String> rebuilt =
        Arrays.stream(moduleInfo.objects())
            .filter(objectInfo -> objectInfo.fieldsConstructor().isPresent())
            .collect(
                Collectors.toMap(
                    ObjectInfo::qualifiedName, DaggerModuleAnnotationProcessor::rebuildMethod));
    var im =
        MethodSpec.methodBuilder("invoke")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(jsonClass)
            .addException(Exception.class)
            .addParameter(jsonClass, "parentJson")
            .addParameter(String.class, "parentName")
            .addParameter(String.class, "fnName")
            .addParameter(
                ParameterizedTypeName.get(
                    ClassName.get(Map.class), ClassName.get(String.class), jsonClass),
                "inputArgs");
    var firstObj = true;
    for (var objectInfo : moduleInfo.objects()) {
      if (firstObj) {
        firstObj = false;
        im.beginControlFlow("if (parentName.equals($S))", objectInfo.name());
      } else {
        im.nextControlFlow("else if (parentName.equals($S))", objectInfo.name());
      }
      // If there's no constructor, we can initialize the main object here as it's the same for
      // all.
      // But if there's a constructor we want to inline it under the function branch.
      if (objectInfo.constructor().isEmpty()) {
        // The Dang entrypoint declares a constructor for an entry object without one, which
        // answers with its empty state.
        im.beginControlFlow("if (fnName.equals(\"\"))")
            .addStatement("return $T.from($S)", jsonClass, "{}")
            .endControlFlow();
        im.addCode(receiver(objectInfo));
      }
      var firstFn = true;
      for (var fnInfo : objectInfo.functions()) {
        if (firstFn) {
          firstFn = false;
          im.beginControlFlow("if (fnName.equals($S))", fnInfo.name());
        } else {
          im.nextControlFlow("else if (fnName.equals($S))", fnInfo.name());
        }
        im.addCode(functionInvoke(objectInfo, fnInfo, rebuilt));
      }

      if (objectInfo.constructor().isPresent()) {
        if (firstFn) {
          firstFn = false;
          im.beginControlFlow("if (fnName.equals(\"\"))");
        } else {
          im.nextControlFlow("if (fnName.equals(\"\"))");
        }
        im.addCode(functionInvoke(objectInfo, objectInfo.constructor().get(), rebuilt));
      }

      if (!firstFn) {
        im.endControlFlow(); // functions
      }
    }
    im.endControlFlow() // objects
        .addStatement(
            "throw new $T(new $T(\"unknown function \" + fnName))",
            InvocationTargetException.class,
            java.lang.Error.class);

    var f =
        JavaFile.builder(
                "io.dagger.gen.entrypoint",
                TypeSpec.classBuilder("Entrypoint")
                    .addModifiers(Modifier.PUBLIC)
                    .addMethod(
                        MethodSpec.methodBuilder("main")
                            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                            .addException(Exception.class)
                            .returns(void.class)
                            .addParameter(String[].class, "args")
                            .beginControlFlow(
                                "if (args.length == 0 || !args[0].equals($S))", "engine-call")
                            .addStatement(
                                "throw new $T($S)",
                                IllegalArgumentException.class,
                                "usage: engine-call [--output PATH]")
                            .endControlFlow()
                            .addStatement(
                                "$T.exit($T.engineCall(args, $T::from, Entrypoint::invoke))",
                                System.class,
                                ModuleDispatcher.class,
                                jsonClass)
                            .build())
                    .addMethod(im.build())
                    .addMethods(
                        Arrays.stream(moduleInfo.objects())
                            .filter(objectInfo -> objectInfo.fieldsConstructor().isPresent())
                            .map(objectInfo -> rebuild(objectInfo, rebuilt))
                            .toList())
                    .build())
            .addFileComment("This class has been generated by dagger-java-sdk. DO NOT EDIT.")
            .indent("  ")
            .build();

    return f;
  }

  private static CodeBlock receiver(ObjectInfo objectInfo) {
    ClassName objName = ClassName.bestGuess(objectInfo.qualifiedName());
    CodeBlock.Builder code = CodeBlock.builder();
    if (objectInfo.fieldsConstructor().isEmpty()) {
      return code.addStatement(
              "$T clazz = Class.forName($S)", Class.class, objectInfo.qualifiedName())
          .addStatement(
              "$T obj = ($T) $T.fromJSON(parentJson, clazz)", objName, objName, JsonConverter.class)
          .build();
    }
    return code.addStatement("$T obj = $L(parentJson)", objName, rebuildMethod(objectInfo)).build();
  }

  private static String rebuildMethod(ObjectInfo objectInfo) {
    return "rebuild" + objectInfo.name();
  }

  /**
   * The object of the JSON state {@code parentJson}, built with its constructor of properties,
   * because JSON-B leaves the final fields of val properties unset.
   */
  private static MethodSpec rebuild(ObjectInfo objectInfo, Map<String, String> rebuilt) {
    ClassName objName = ClassName.bestGuess(objectInfo.qualifiedName());
    ParameterInfo[] parameters = objectInfo.fieldsConstructor().get();
    // ModuleDispatcher passes a JSON null as the scalar "null", which has no fields.
    CodeBlock.Builder code =
        CodeBlock.builder()
            .beginControlFlow("if ($T.isNull(parentJson))", ModuleDispatcher.class)
            .addStatement("return null")
            .endControlFlow()
            .addStatement(
                "$T<$T, $T> parentFields = $T.fields(parentJson, $T::from)",
                Map.class,
                String.class,
                DaggerType.JSON_CLASS,
                ModuleDispatcher.class,
                DaggerType.JSON_CLASS);
    decodeArguments(code, parameters, "parentFields", rebuilt);
    code.addStatement("$T obj = new $T($L)", objName, objName, argumentList(parameters));
    // The constructor sets the properties it takes; a var declared in the class body gets the
    // value it had through its setter.
    Set<String> constructed =
        Arrays.stream(parameters).map(ParameterInfo::name).collect(Collectors.toSet());
    ParameterInfo[] vars =
        Arrays.stream(objectInfo.fields())
            .filter(field -> field.settable() && !constructed.contains(field.name()))
            .map(
                field ->
                    new ParameterInfo(
                        field.name(),
                        "",
                        field.type(),
                        false,
                        true,
                        false,
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty()))
            .toArray(ParameterInfo[]::new);
    decodeArguments(code, vars, "parentFields", rebuilt);
    for (ParameterInfo property : vars) {
      code.beginControlFlow("if (parentFields.get($S) != null)", property.name())
          .addStatement("obj.$L($L)", setter(property.name()), property.name())
          .endControlFlow();
    }
    code.addStatement("return obj");
    return MethodSpec.methodBuilder(rebuildMethod(objectInfo))
        .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
        .returns(objName)
        .addParameter(DaggerType.JSON_CLASS, "parentJson")
        .addException(Exception.class)
        .addCode(code.build())
        .build();
  }

  private static CodeBlock functionInvoke(
      ObjectInfo objectInfo, FunctionInfo fnInfo, Map<String, String> rebuilt) {
    CodeBlock.Builder code = CodeBlock.builder();
    DaggerType returnType = DaggerType.of(fnInfo.returnType());
    CodeBlock fnReturnType = returnType.toJavaType();

    ClassName objName = ClassName.bestGuess(objectInfo.qualifiedName());
    if (objectInfo.constructor().isPresent() && !fnInfo.name().equals("<init>")) {
      // the object initialization has been skipped, it has to be done here
      code.add(receiver(objectInfo));
    }

    decodeArguments(code, fnInfo.parameters(), "inputArgs", rebuilt);

    boolean returnsVoid = fnInfo.returnType().typeName().equals("void");
    boolean isConstructor = objectInfo.constructor().isPresent() && fnInfo.name().equals("<init>");
    // A suspend function or a call with default values returns a boxed result, which the primitive
    // type of the schema can't cast.
    boolean primitive = getTypeKind(fnInfo.returnType().kindName()).isPrimitive();
    CodeBlock boxedResult =
        returnsVoid ? null : primitive ? CodeBlock.of("$T", java.lang.Object.class) : fnReturnType;
    boolean defaults = Arrays.stream(fnInfo.parameters()).anyMatch(ParameterInfo::defaulted);
    if (defaults) {
      code.addStatement("int res_defaults = 0");
      ParameterInfo[] parameters = fnInfo.parameters();
      for (int i = 0; i < parameters.length; i++) {
        if (parameters[i].defaulted()) {
          code.beginControlFlow(
                  "if (inputArgs.get($S) == null || $T.isNull(inputArgs.get($S)))",
                  parameters[i].name(),
                  ModuleDispatcher.class,
                  parameters[i].name())
              .addStatement("res_defaults |= 1 << $L", i)
              .endControlFlow();
        }
      }
    }
    if (fnInfo.suspend()) {
      callSuspend(code, fnInfo, defaults, boxedResult);
    } else if (defaults) {
      CodeBlock call =
          CodeBlock.of(
              "$T.callWithDefaults(obj, $S, res_defaults, new Object[] {$L})",
              ModuleDispatcher.class,
              fnInfo.qName(),
              argumentList(fnInfo.parameters()));
      if (returnsVoid) {
        code.addStatement("$L", call);
      } else {
        code.add(boxedResult).add(" res = (").add(boxedResult).add(") $L;\n", call);
      }
    } else if (isConstructor) {
      code.add("$T res = new $T(", objName, objName);
    } else if (returnsVoid) {
      code.add("obj.$L(", fnInfo.qName());
    } else {
      code.add(fnReturnType).add(" res = obj.$L(", fnInfo.qName());
    }
    if (!fnInfo.suspend() && !defaults) {
      code.add(argumentList(fnInfo.parameters())).add(");\n");
    }
    if (returnsVoid && !isConstructor) {
      code.addStatement("return $T.toJSON(null)", JsonConverter.class);
    } else if (objectInfo.isCollection() && !isConstructor) {
      CodeBlock value = returnType.valueForSerialization("res");
      code.addStatement(
          "return $T.collectionResult(parentJson, obj, $L, $T.toJSON($L), $T::from)",
          ModuleDispatcher.class,
          value,
          JsonConverter.class,
          value,
          DaggerType.JSON_CLASS);
    } else {
      code.addStatement(
          "return $T.toJSON($L)", JsonConverter.class, returnType.valueForSerialization("res"));
    }

    return code.build();
  }

  /**
   * Call a suspend function with a Continuation that completes a future, and wait for it: kotlinc
   * returns the result, or COROUTINE_SUSPENDED and resumes the Continuation later.
   */
  private static void callSuspend(
      CodeBlock.Builder code, FunctionInfo fnInfo, boolean defaults, CodeBlock result) {
    ClassName continuation = ClassName.get("kotlin.coroutines", "Continuation");
    TypeSpec resume =
        TypeSpec.anonymousClassBuilder("")
            .addSuperinterface(
                ParameterizedTypeName.get(continuation, ClassName.get(java.lang.Object.class)))
            .addMethod(
                MethodSpec.methodBuilder("getContext")
                    .addAnnotation(Override.class)
                    .addModifiers(Modifier.PUBLIC)
                    .returns(ClassName.get("kotlin.coroutines", "CoroutineContext"))
                    .addStatement(
                        "return $T.INSTANCE",
                        ClassName.get("kotlin.coroutines", "EmptyCoroutineContext"))
                    .build())
            .addMethod(
                MethodSpec.methodBuilder("resumeWith")
                    .addAnnotation(Override.class)
                    .addModifiers(Modifier.PUBLIC)
                    .addParameter(java.lang.Object.class, "result")
                    .beginControlFlow("try")
                    .addStatement("$T.throwOnFailure(result)", ClassName.get("kotlin", "ResultKt"))
                    .addStatement("res_future.complete(result)")
                    .nextControlFlow("catch ($T e)", Throwable.class)
                    .addStatement("res_future.completeExceptionally(e)")
                    .endControlFlow()
                    .build())
            .build();
    code.addStatement(
            "$T<$T> res_future = new $T<>()",
            CompletableFuture.class,
            java.lang.Object.class,
            CompletableFuture.class)
        .add(
            defaults
                ? CodeBlock.of(
                    "$T res_value = $T.callWithDefaults(obj, $S, res_defaults, new Object[] {",
                    java.lang.Object.class,
                    ModuleDispatcher.class,
                    fnInfo.qName())
                : CodeBlock.of("$T res_value = obj.$L(", java.lang.Object.class, fnInfo.qName()))
        .add(argumentList(fnInfo.parameters()))
        .add(fnInfo.parameters().length == 0 ? "" : ", ")
        .add("$L$L);\n", resume, defaults ? "}" : "")
        .beginControlFlow(
            "if (res_value != $T.getCOROUTINE_SUSPENDED())",
            ClassName.get("kotlin.coroutines.intrinsics", "IntrinsicsKt"))
        .addStatement("res_future.complete(res_value)")
        .endControlFlow();
    if (result == null) {
      code.addStatement("$T.await(res_future)", ModuleDispatcher.class);
    } else {
      code.add(result)
          .add(" res = (")
          .add(result)
          .add(") $T.await(res_future);\n", ModuleDispatcher.class);
    }
  }

  private static void decodeArguments(
      CodeBlock.Builder code,
      ParameterInfo[] parameters,
      String source,
      Map<String, String> rebuilt) {
    CodeBlock startAsList = CodeBlock.of("$T.asList(", Arrays.class);
    CodeBlock endAsList = CodeBlock.of(")");
    CodeBlock empty = CodeBlock.of("");
    for (var parameterInfo : parameters) {
      DaggerType type = DaggerType.of(parameterInfo.type());
      CodeBlock paramType = type.toJavaType();
      CodeBlock classType = type.toClass();

      String defaultValue = "null";
      TypeKind tk = getTypeKind(parameterInfo.type().kindName());
      if (tk == TypeKind.INT
          || tk == TypeKind.LONG
          || tk == TypeKind.DOUBLE
          || tk == TypeKind.FLOAT
          || tk == TypeKind.SHORT
          || tk == TypeKind.BYTE
          || tk == TypeKind.CHAR) {
        defaultValue = "0";
      } else if (tk == TypeKind.BOOLEAN) {
        defaultValue = "false";
      }
      String typeName = parameterInfo.type().typeName();
      String rebuild =
          rebuilt.get(
              type.isList()
                  ? typeName.substring("java.util.List<".length(), typeName.length() - 1)
                  : typeName);
      code.add(paramType)
          .add(" $L = $L;\n", parameterInfo.name(), defaultValue)
          .beginControlFlow(
              "if ($L.get($S) != null$L)",
              source,
              parameterInfo.name(),
              parameterInfo.defaulted()
                  ? CodeBlock.of(
                      " && !$T.isNull($L.get($S))",
                      ModuleDispatcher.class,
                      source,
                      parameterInfo.name())
                  : "");
      if (rebuild != null && type.isList()) {
        code.beginControlFlow(
                "if (!$T.isNull($L.get($S)))", ModuleDispatcher.class, source, parameterInfo.name())
            .addStatement("$L = new $T<>()", parameterInfo.name(), ArrayList.class)
            .beginControlFlow(
                "for ($T $L_item : $T.elements($L.get($S), $T::from))",
                DaggerType.JSON_CLASS,
                parameterInfo.name(),
                ModuleDispatcher.class,
                source,
                parameterInfo.name(),
                DaggerType.JSON_CLASS)
            .addStatement(
                "$L.add($L($L_item))", parameterInfo.name(), rebuild, parameterInfo.name())
            .endControlFlow()
            .endControlFlow();
      } else if (rebuild != null) {
        code.addStatement(
            "$L = $L($L.get($S))", parameterInfo.name(), rebuild, source, parameterInfo.name());
      } else {
        code.addStatement(
            CodeBlock.builder()
                .add("$L = ", parameterInfo.name())
                .add(type.isList() ? startAsList : empty)
                .add("$T.fromJSON($L.get($S), ", JsonConverter.class, source, parameterInfo.name())
                .add(classType)
                .add(")")
                .add(type.isList() ? endAsList : empty)
                .build());
      }
      code.endControlFlow();

      if (!parameterInfo.optional()
          && !parameterInfo.nullable()
          && !parameterInfo.defaulted()
          && !tk.isPrimitive()) {
        code.addStatement(
            "$T.requireNonNull($L, \"$L must not be null\")",
            Objects.class,
            parameterInfo.name(),
            parameterInfo.name());
      } else if (parameterInfo.optional()) {
        code.addStatement(
            "var $L_opt = $T.ofNullable($L)",
            parameterInfo.name(),
            Optional.class,
            parameterInfo.name());
      }
    }
  }

  private static CodeBlock argumentList(ParameterInfo[] parameters) {
    return CodeBlock.join(
        Arrays.stream(parameters)
            .map(
                p ->
                    CodeBlock.of(
                        "$L",
                        p.optional()
                            ? CodeBlock.of("$L_opt", p.name())
                            : CodeBlock.of("$L", p.name())))
            .collect(Collectors.toList()),
        ", ");
  }

  public static TypeKind getTypeKind(String name) {
    try {
      TypeKind kind = TypeKind.valueOf(name);
      return kind;
    } catch (IllegalArgumentException e) {
      return TypeKind.DECLARED;
    }
  }

  @Override
  public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
    ModuleInfo moduleInfo = generateModuleInfo(annotations, roundEnv);

    if (moduleInfo.objects().length == 0) {
      return true;
    }

    DaggerType.setKnownEnums(moduleInfo.enumInfos().keySet());

    try {
      JavaFile f = generate(moduleInfo);

      f.writeTo(processingEnv.getFiler());
      writeDangEntrypoint(moduleInfo);
    } catch (IOException e) {
      throw new RuntimeException(e);
    }

    return true;
  }

  /**
   * Written beside the compiled classes rather than with the generated sources, which generation
   * vendors as the module's Java sources.
   */
  private void writeDangEntrypoint(ModuleInfo moduleInfo) throws IOException {
    FileObject file =
        processingEnv
            .getFiler()
            .createResource(StandardLocation.CLASS_OUTPUT, "", "dagger/entrypoint/main.dang");
    try (Writer writer = file.openWriter()) {
      writer.write(
          DangEntrypointRenderer.render(
              moduleInfo,
              System.getenv("_DAGGER_JAVA_SDK_MODULE_NAME"),
              Objects.requireNonNullElse(System.getenv("_DAGGER_JAVA_SDK_CLIENT_VERSION"), "")));
    }
  }

  private static Boolean isNotBlank(String str) {
    return str != null && !str.isBlank();
  }

  private String parseSimpleDescription(Element element) {
    String javadocString = elementUtils.getDocComment(element);
    if (javadocString == null) {
      return "";
    }
    return StaticJavaParser.parseJavadoc(javadocString, false).getDescription().toText().trim();
  }

  private String parseModuleDescription(Element element) {
    Module annotation = element.getAnnotation(Module.class);
    if (annotation != null && !annotation.description().isEmpty()) {
      return annotation.description();
    }
    return parseJavaDocDescription(element);
  }

  private String parseObjectDescription(Element element) {
    Object annotation = element.getAnnotation(Object.class);
    if (annotation != null && !annotation.description().isEmpty()) {
      return annotation.description();
    }
    return parseJavaDocDescription(element);
  }

  private String parseFunctionDescription(Element element) {
    Function annotation = element.getAnnotation(Function.class);
    if (annotation != null && !annotation.description().isEmpty()) {
      return annotation.description();
    }
    return parseJavaDocDescription(element);
  }

  private String parseJavaDocDescription(Element element) {
    String javadocString = elementUtils.getDocComment(element);
    if (javadocString != null) {
      return StaticJavaParser.parseJavadoc(javadocString, false).getDescription().toText().trim();
    }
    return "";
  }

  private String parseParameterDescription(Element element, String paramName) {
    String javadocString = elementUtils.getDocComment(element);
    if (javadocString == null) {
      return "";
    }
    Javadoc javadoc = StaticJavaParser.parseJavadoc(javadocString, false);
    Optional<JavadocBlockTag> blockTag =
        javadoc.getBlockTags().stream()
            .filter(tag -> tag.getType() == Type.PARAM)
            .filter(tag -> tag.getName().isPresent() && tag.getName().get().equals(paramName))
            .findFirst();
    return blockTag.map(tag -> tag.getContent().toText()).orElse("");
  }

  static boolean areSimilar(String str1, String str2) {
    return normalize(str1).equals(normalize(str2));
  }

  private static String normalize(String str) {
    if (str == null) {
      return "";
    }
    return str.replaceAll("[-_]", " ") // Replace kebab and snake case delimiters with spaces
        .replaceAll("([a-z])([A-Z])", "$1 $2") // Split camel case words
        .toLowerCase(Locale.ROOT) // Convert to lowercase
        .replaceAll("\\s+", ""); // Remove all spaces
  }
}
