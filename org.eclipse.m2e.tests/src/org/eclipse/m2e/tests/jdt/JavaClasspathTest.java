/*******************************************************************************
 * Copyright (c) 2010, 2026 Sonatype, Inc. and others.
 * All rights reserved. This program and the accompanying materials
 * are made available under the terms of the Eclipse Public License 2.0
 * which accompanies this distribution, and is available at
 * https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *
 * Contributors:
 *      Sonatype, Inc. - initial API and implementation
 *******************************************************************************/

package org.eclipse.m2e.tests.jdt;

import static org.eclipse.m2e.tests.common.ClasspathHelpers.JRE_CONTAINER;
import static org.eclipse.m2e.tests.common.ClasspathHelpers.M2E_CONTAINER;
import static org.eclipse.m2e.tests.common.ClasspathHelpers.assertClasspath;
import static org.eclipse.m2e.tests.common.ClasspathHelpers.getClasspathAttribute;
import static org.eclipse.m2e.tests.common.MavenProjectHelpers.copyContent;
import static org.eclipse.m2e.tests.common.MavenProjectHelpers.importProject;
import static org.eclipse.m2e.tests.common.MavenProjectHelpers.importProjects;
import static org.eclipse.m2e.tests.common.MavenProjectHelpers.monitor;
import static org.eclipse.m2e.tests.common.MavenProjectHelpers.waitForJobsToComplete;
import static org.eclipse.m2e.tests.common.WorkspaceHelpers.assertNoErrors;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IWorkspace;
import org.eclipse.core.resources.IncrementalProjectBuilder;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.IAccessRule;
import org.eclipse.jdt.core.IClasspathAttribute;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.launching.JavaRuntime;
import org.eclipse.jdt.launching.environments.IExecutionEnvironment;

import org.eclipse.m2e.core.MavenPlugin;
import org.eclipse.m2e.core.embedder.IMaven;
import org.eclipse.m2e.core.project.ResolverConfiguration;
import org.eclipse.m2e.jdt.IClasspathDescriptor;
import org.eclipse.m2e.jdt.IClasspathEntryDescriptor;
import org.eclipse.m2e.jdt.IClasspathManager;
import org.eclipse.m2e.jdt.internal.BuildPathManager;
import org.eclipse.m2e.jdt.internal.ClasspathDescriptor;
import org.eclipse.m2e.jdt.internal.MavenClasspathHelpers;
import org.eclipse.m2e.tests.common.MavenProjectTest;
import org.eclipse.m2e.tests.common.ClasspathHelpers;
import org.eclipse.m2e.tests.common.WorkspaceHelpers;


@MavenProjectTest
public class JavaClasspathTest {

  private final IWorkspace workspace = ResourcesPlugin.getWorkspace();

  @Test
  public void testImport() throws Exception {
    IProject project = importProject("customclasspath-p001", "projects/customclasspath/p001",
        new ResolverConfiguration());
    assertNoErrors(project);
    ClasspathHelpers.assertClasspath(project, "/customclasspath-p001/src/main/java",
        "/customclasspath-p001/src/main/java2", JRE_CONTAINER, M2E_CONTAINER, "/customclasspath-p001/src/test/java");
  }

  @Test
  public void testStaleDerivedEntries() throws Exception {
    IProject project = importProject("customclasspath-p001", "projects/customclasspath/p001",
        new ResolverConfiguration());
    assertNoErrors(project);
    copyContent(project, "pom-custom-source-root.xml", "pom.xml");

    updateProjectConfiguration(project);
    assertNoErrors(project);
    // stale pom-derived classpath entries are removed after new entries have been added to the classpath
    // this results in unexpected classpath order, i.e. compile sources appear *after* test sources in some cases
    ClasspathHelpers.assertClasspath(project, "/customclasspath-p001/src/main/java2",
        JRE_CONTAINER, M2E_CONTAINER,
        "/customclasspath-p001/src/test/java", "/customclasspath-p001/src/main/java3");
  }

  @Test
  public void testClasspathContainers() throws Exception {
    IProject project = importProject("customclasspath-classpath-containers",
        "projects/customclasspath/classpath-containers", new ResolverConfiguration());

    String container1 = "container1";
    Map<String, IClasspathEntry> map = assertClasspath(project,
        "org.eclipse.jdt.launching.JRE_CONTAINER/.*",//
        M2E_CONTAINER, //
        container1, //
            "/customclasspath-classpath-containers/src/main/java", //
        "/customclasspath-classpath-containers/src/test/java");
    Assertions
        .assertNull(getClasspathAttribute(map.get(container1), IClasspathManager.POMDERIVED_ATTRIBUTE));
  }

  @Test
  public void test370685_PreserveResourcesOnUpdate() throws Exception {
    IProject project = importProject("projects/370685_missingResources/pom.xml");
    //assertNoErrors(project);

    IJavaProject javaProject = JavaCore.create(project);
    IClasspathEntry[] originalCp = javaProject.getRawClasspath();
    //first assert that items are there...
    assertClasspath(new String[] {"/project/src/main/java", "/project/src/main/resources", "/project/src/test/java",
        M2E_CONTAINER, JRE_CONTAINER}, originalCp);
    //update the project
    updateProjectConfiguration(project);
    //check that classpath is still there...
    javaProject = JavaCore.create(project);
    IClasspathEntry[] updatedCp = javaProject.getRawClasspath();
    assertEquals(originalCp.length, updatedCp.length, "classpath changed on update");
    for(int i = 0; i < originalCp.length; i++ ) {
      assertEquals(originalCp[i], updatedCp[i], "classpath entry changed");
    }
  }

  @Test
  public void test486739_PreserveExportedOnUpdate() throws Exception {
    IProject project = importProject("projects/486739_exportedContainer/pom.xml");
    //assertNoErrors(project);

    IJavaProject javaProject = JavaCore.create(project);
    IClasspathEntry[] originalCp = javaProject.getRawClasspath();

    IClasspathEntry entry = assertClasspath(project, M2E_CONTAINER).get(M2E_CONTAINER);
    assertFalse(entry.isExported());
    for(int i = 0; i < originalCp.length; i++ ) {
      if(originalCp[i] == entry) {
        originalCp[i] = MavenClasspathHelpers.getDefaultContainerEntry(true);
      }
    }
    javaProject.setRawClasspath(originalCp, monitor);

    updateProjectConfiguration(project);

    javaProject = JavaCore.create(project);
    IClasspathEntry[] updatedCp = javaProject.getRawClasspath();
    assertEquals(originalCp.length, updatedCp.length, "classpath changed on update");
    IClasspathEntry udpated = assertClasspath(project, M2E_CONTAINER).get(M2E_CONTAINER);
    assertTrue(udpated.isExported());
  }

  @Test
  public void test398121_PreserveOrderOfClasspathContainersOnUpdate() throws Exception {
    IProject project = importProject("orderOf-classpath-containers", "projects/customclasspath/classpath-containers",
        new ResolverConfiguration());

    IJavaProject javaProject = JavaCore.create(project);
    IClasspathEntry[] cp = javaProject.getRawClasspath();
    assertClasspath(project,
        "org.eclipse.jdt.launching.JRE_CONTAINER/.*",//
        M2E_CONTAINER, //
            "container1",//
            "/orderOf-classpath-containers/src/main/java", //
        "/orderOf-classpath-containers/src/test/java");

    // Simulate user changes the order or the classpath entries. The order should be preserved during update if nothing changes in the pom.xml

    IClasspathEntry[] newOrder = new IClasspathEntry[] {cp[2], cp[3], cp[1], cp[0], cp[4]};

    javaProject.setRawClasspath(newOrder, null);

    updateProjectConfiguration(project);

    cp = javaProject.getRawClasspath();
    assertClasspath(new String[] {//
        "container1",//
            "/orderOf-classpath-containers/src/main/java", //
        M2E_CONTAINER, //
            "org.eclipse.jdt.launching.JRE_CONTAINER/.*",//
            "/orderOf-classpath-containers/src/test/java" //
        }, cp);

    // Simulate another change to the classpath

    newOrder = new IClasspathEntry[] {cp[0], cp[1], cp[3], cp[2], cp[4]};

    javaProject.setRawClasspath(newOrder, null);

    updateProjectConfiguration(project);

    cp = javaProject.getRawClasspath();
    assertClasspath(new String[] {//
        "container1",//
            "/orderOf-classpath-containers/src/main/java", //
            "org.eclipse.jdt.launching.JRE_CONTAINER/.*",//
        M2E_CONTAINER, //
            "/orderOf-classpath-containers/src/test/java" //
        }, cp);

  }

  @Test
  public void test394042_ClasspathEntry4() throws Exception {
    installJUnitInLocalRepository();
    IProject project = importProject("projects/394042_ClasspathEntry4/pom.xml");
    assertNoErrors(project);
    String junitJar = "M2_REPO/junit/junit/4.13.1/junit-4.13.1.jar";
    Map<String, IClasspathEntry> map = assertClasspath(project, junitJar, //
            "org.eclipse.jdt.launching.JRE_CONTAINER/.*",//
            "/394042_ClasspathEntry4/src/main/java", //
            "/394042_ClasspathEntry4/src/test/java", //
        M2E_CONTAINER);

    //Check Variable classpath entry attributes/accessrules are preserved
    IClasspathEntry junit = map.get(junitJar);

    assertEquals("/foo/bar/sources.jar", junit.getSourceAttachmentPath().toPortableString());

    assertEquals(2, junit.getExtraAttributes().length);
    assertEquals("file:/foo/bar/javadoc/", getClasspathAttribute(junit, "javadoc_location").getValue());
    assertEquals("UTF-8", getClasspathAttribute(junit, "source_encoding").getValue());

    assertEquals(1, junit.getAccessRules().length);
    assertEquals("foo/bar/**", junit.getAccessRules()[0].getPattern().toPortableString());
  }

  @Test
  public void test466518_classpathJREOrder() throws Exception {
    IProject project = importProject("projects/466518_classpathJREOrder/pom.xml");
    WorkspaceHelpers.assertNoErrors(project);
    assertClasspath(project,
        "/466518-project/src/main/java", //
            "/466518-project/src/test/java", //
            "org.eclipse.jdt.launching.JRE_CONTAINER/.*",//
        M2E_CONTAINER);

    copyContent(project, "pom_changed.xml", "pom.xml");
    updateProjectConfiguration(project);
    WorkspaceHelpers.assertNoErrors(project);

    assertClasspath(project,
        "/466518-project/src/main/java", //
        "/466518-project/src/test/java", //
        "org.eclipse.jdt.launching.JRE_CONTAINER/.*",//
        M2E_CONTAINER);
  }

  @Test
  public void test388541_KeepClasspathAttributes() throws Exception {
    installJUnitInLocalRepository();
    IProject project = importProject("projects/388541/pom.xml");
    assertNoErrors(project);
    String srcMain = "/388541/src/main/java";
    Map<String, IClasspathEntry> map = assertClasspath(project,
        "M2_REPO/junit/junit/4.13.1/junit-4.13.1.jar", //
        "org.eclipse.jdt.launching.JRE_CONTAINER/.*", //
        srcMain, //
        "/388541/src/test/java", //
        M2E_CONTAINER);

    //Check Variable classpath entry attributes/accessrules are preserved
    IClasspathEntry javaSource = map.get(srcMain);

    assertEquals("bar", getClasspathAttribute(javaSource, "foo").getValue(), "foo value should not change");
    assertEquals("true",
        getClasspathAttribute(javaSource, "ignore_option_problems").getValue(), "ignore_option_problems value should not change");
    assertEquals("true",
        getClasspathAttribute(javaSource, "maven.pomderived").getValue(), "maven.pomderived value should change");
    assertNull(getClasspathAttribute(javaSource, "foobar"), "foobar value should have been removed");

  }

  @Test
  public void test480137_addingResourceFoldersAreNotRemovedDuringConfigurationUpdate() throws Exception {
    IProject project = importProject("480137_addingResourceFoldersUnstable",
        "projects/480137_addingResourceFoldersUnstable", new ResolverConfiguration());
    assertNoErrors(project);

    assertClasspath(project,
        "/480137_addingResourceFoldersUnstable/src/main/java", //
        "/480137_addingResourceFoldersUnstable/src/main/js", //
        "/480137_addingResourceFoldersUnstable/src/test/java", //
        "/480137_addingResourceFoldersUnstable/src/test/js", //
        "org.eclipse.jdt.launching.JRE_CONTAINER/.*", //
        M2E_CONTAINER);

    MavenPlugin.getProjectConfigurationManager().updateProjectConfiguration(project, monitor);

    assertClasspath(project,
        "/480137_addingResourceFoldersUnstable/src/main/java", //
        "/480137_addingResourceFoldersUnstable/src/main/js", //
        "/480137_addingResourceFoldersUnstable/src/test/java", //
        "/480137_addingResourceFoldersUnstable/src/test/js", //
        "org.eclipse.jdt.launching.JRE_CONTAINER/.*", //
        M2E_CONTAINER);
  }

  @Test
  public void test525880_JavaAccessRulesArePreservedOnUpdate() throws Exception {
    IProject project = importProject("projects/525880_java_pom_with_access_rules/pom.xml");
    addAccessRulesToClasspathContainers(JavaCore.create(project));
    assertContainersHaveAccessRules(JavaCore.create(project));

    updateProjectConfiguration(project);

    assertContainersHaveAccessRules(JavaCore.create(project));
  }

  @ParameterizedTest
  @ValueSource(strings = {"parameters", "compilerArgs", "compilerArgument"})
  public void test518218_configureMethodParametersGeneration(String configuration) throws Exception {
    IProject project = importProject("projects/518218/" + configuration + "/pom.xml");
    IJavaProject javaProject = JavaCore.create(project);
    assertEquals(JavaCore.GENERATE, javaProject.getOption(JavaCore.COMPILER_CODEGEN_METHOD_PARAMETERS_ATTR, false));
  }

  @Test
  public void test534049_SetReleaseFlag() throws Exception {
    IProject project = importProject("projects/release-flag/pom.xml");
    IJavaProject javaProject = JavaCore.create(project);
    assertEquals(JavaCore.DISABLED, javaProject.getOption(JavaCore.COMPILER_RELEASE, false));

    copyContent(project, "pom-release.xml", "pom.xml");
    updateProjectConfiguration(project);
    javaProject = JavaCore.create(project);
    assertEquals(JavaCore.ENABLED, javaProject.getOption(JavaCore.COMPILER_RELEASE, false));
  }

  @Test
  public void test526858_TestClasspathAttributeOnJar() throws Exception {
    IProject project = importProject("projects/526858-test-classpath/jar-dependencies/pom.xml");

    String srcMain = "/jar-dependencies/src/main/java";
    String srcTest = "/jar-dependencies/src/test/java";
    Map<String, IClasspathEntry> map = assertClasspath(project,
        srcMain, //
        srcTest, //
        "org.eclipse.jdt.launching.JRE_CONTAINER/.*", //
        M2E_CONTAINER);
    assertNotTest(map.get(srcMain));
    assertTest(map.get(srcTest));

    IClasspathEntry[] classpathEntries = BuildPathManager.getMaven2ClasspathContainer(JavaCore.create(project))
        .getClasspathEntries();
    assertEquals(6, classpathEntries.length, "" + Arrays.asList(classpathEntries));
    //test dependency
    assertEquals("junit-4.13.2.jar", classpathEntries[0].getPath().lastSegment());
    assertTest(classpathEntries[0]);
    //compile dependency
    assertEquals("commons-io-2.17.0.jar", classpathEntries[2].getPath().lastSegment());
    assertNotTest(classpathEntries[2]);
    //test + transitive test dependencies
    assertEquals("commons-beanutils-1.11.0.jar", classpathEntries[3].getPath().lastSegment());
    assertTest(classpathEntries[3]);
  }

  @Test
  public void test526858_TestClasspathAttributeOnProject() throws Exception {
    IProject[] projects = importProjects("projects/526858-test-classpath/",
        new String[] {"jar-dependencies/pom.xml", "project-dependencies-1/pom.xml"}, new ResolverConfiguration());

    IJavaProject javaProject = JavaCore.create(projects[1]);

    IClasspathEntry[] classpathEntries = BuildPathManager.getMaven2ClasspathContainer(javaProject)
        .getClasspathEntries();
    assertEquals(2, classpathEntries.length, "" + Arrays.asList(classpathEntries));
    //project dependency
    assertEquals("jar-dependencies", classpathEntries[0].getPath().lastSegment());
    assertTest(classpathEntries[0]);
    assertDoesntExportTests(classpathEntries[0]);

    //transitive test dependency
    assertEquals("commons-io-2.17.0.jar", classpathEntries[1].getPath().lastSegment());
    assertTest(classpathEntries[1]);
  }

  @Test
  public void test414645_TestClasspathAttributeOnRuntimeJarDependencies() throws Exception {
    IProject project = importProject("projects/414645-no-runtime-scope-in-main/runtime-jar-dependencies/pom.xml");

    IJavaProject javaProject = JavaCore.create(project);

    IClasspathEntry[] classpathEntries = BuildPathManager.getMaven2ClasspathContainer(javaProject)
        .getClasspathEntries();
    assertEquals(3, classpathEntries.length, "" + Arrays.asList(classpathEntries));
    //runtime dependencies
    assertEquals("commons-beanutils-1.11.0.jar", classpathEntries[0].getPath().lastSegment());
    assertTest(classpathEntries[0]);
  }

  @Test
  public void test414645_TestClasspathAttributeOnRuntimeProjectDependencies() throws Exception {
    IProject[] projects = importProjects("projects/414645-no-runtime-scope-in-main/",
        new String[] {"runtime-jar-dependencies/pom.xml", "runtime-project-dependencies/pom.xml"},
        new ResolverConfiguration());

    IJavaProject javaProject = JavaCore.create(projects[1]);

    IClasspathEntry[] classpathEntries = BuildPathManager.getMaven2ClasspathContainer(javaProject)
        .getClasspathEntries();
    assertEquals(4, classpathEntries.length, "" + Arrays.asList(classpathEntries));
    //project dependency
    assertEquals("runtime-jar-dependencies", classpathEntries[0].getPath().lastSegment());
    assertTest(classpathEntries[0]);
    assertDoesntExportTests(classpathEntries[0]);

    //transitive runtime dependency
    assertEquals("commons-beanutils-1.11.0.jar", classpathEntries[1].getPath().lastSegment());
    assertTest(classpathEntries[1]);
  }

  @Test
  public void test526858_ProjectExportingTests() throws Exception {
    IProject[] projects = importProjects("projects/526858-test-classpath/",
        new String[] {"jar-dependencies/pom.xml", "project-dependencies-2/pom.xml"}, new ResolverConfiguration());

    IJavaProject javaProject = JavaCore.create(projects[1]);

    IClasspathEntry[] classpathEntries = BuildPathManager.getMaven2ClasspathContainer(javaProject)
        .getClasspathEntries();
    assertEquals(2, classpathEntries.length, "" + Arrays.asList(classpathEntries));
    //project dependency
    assertEquals("jar-dependencies", classpathEntries[0].getPath().lastSegment());
    assertNotTest(classpathEntries[0]);
    assertExportsTests(classpathEntries[0]);

    //transitive dependency
    assertEquals("commons-io-2.17.0.jar", classpathEntries[1].getPath().lastSegment());
    assertNotTest(classpathEntries[1]);
  }

  @Test
  public void test537851_DisableTestClasspathFlag() throws Exception {
    IProject[] projects = importProjects("projects/537851-test-jar-in-compile-scope/",
        new String[] {"test-jar/pom.xml", "project-consuming-test-jar/pom.xml"}, new ResolverConfiguration());

    workspace.build(IncrementalProjectBuilder.INCREMENTAL_BUILD, monitor);

    IProject testJar = projects[0];
    assertNoErrors(testJar);
    IProject project = projects[1];
    assertNoErrors(project);


    IJavaProject javaTestJar = JavaCore.create(testJar);
    //No test flag on sources
    IClasspathEntry[] cp = javaTestJar.getRawClasspath();
    for(IClasspathEntry cpe : cp) {
      assertNotTest(cpe);
    }

    IClasspathEntry[] classpathEntries = BuildPathManager.getMaven2ClasspathContainer(javaTestJar)
        .getClasspathEntries();
    assertEquals(2, classpathEntries.length, "" + Arrays.asList(classpathEntries));
    //No test flag on dependencies
    assertEquals("junit-4.13.1.jar", classpathEntries[0].getPath().lastSegment());
    assertNotTest(classpathEntries[0]);


    IJavaProject javaProject = JavaCore.create(project);
    classpathEntries = BuildPathManager.getMaven2ClasspathContainer(javaProject)
        .getClasspathEntries();
    assertEquals(3, classpathEntries.length, "" + Arrays.asList(classpathEntries));
    //project dependency
    assertEquals("test-jar", classpathEntries[0].getPath().lastSegment());
    assertNotTest(classpathEntries[0]);
  }

  @Test
  public void test549312_fallbackToLatestEE() throws Exception {
    IProject project = importProject("projects/549312-fallbackToLatestEE/pom.xml");
    String expectedCompliance = getLatestExecutionEnvironment().getComplianceOptions()
        .get(JavaCore.COMPILER_COMPLIANCE);
    IJavaProject javaTestJar = JavaCore.create(project);
    assertEquals(expectedCompliance, javaTestJar.getOptions(false).get(JavaCore.COMPILER_COMPLIANCE));
  }

  private void assertTest(IClasspathEntry entry) {
    IClasspathAttribute cpAttr = getClasspathAttribute(entry, IClasspathManager.TEST_ATTRIBUTE);
    assertNotNull(cpAttr, entry.getPath().lastSegment() + " is missing the test attribute");
    assertEquals("true", cpAttr.getValue(), entry.getPath().lastSegment() + " is missing the test attribute");
  }

  private void assertNotTest(IClasspathEntry entry) {
    IClasspathAttribute cpAttr = getClasspathAttribute(entry, IClasspathManager.TEST_ATTRIBUTE);
    assertNull(cpAttr, entry.getPath().lastSegment() + " should not have the test attribute");
  }

  private void assertExportsTests(IClasspathEntry entry) {
    IClasspathAttribute cpAttr = getClasspathAttribute(entry, IClasspathManager.WITHOUT_TEST_CODE);
    assertNull(cpAttr, entry.getPath().lastSegment() + " should not have the without_test_code attribute");
  }

  private void assertDoesntExportTests(IClasspathEntry entry) {
    IClasspathAttribute cpAttr = getClasspathAttribute(entry, IClasspathManager.WITHOUT_TEST_CODE);
    assertNotNull(cpAttr, entry.getPath().lastSegment() + " is missing the without_test_code attribute");
    assertEquals("true",
        cpAttr.getValue(), entry.getPath().lastSegment() + " is missing the without_test_code attribute");
  }

  private void updateProjectConfiguration(IProject project) throws CoreException, InterruptedException {
    MavenPlugin.getProjectConfigurationManager().updateProjectConfiguration(project, monitor);
    waitForJobsToComplete();
  }

  private void assertContainersHaveAccessRules(IJavaProject javaProject) throws JavaModelException {
    List<IClasspathEntry> containerEntries = Stream.of(javaProject.getRawClasspath())
        .filter(mavenClasspathEntry()).collect(Collectors.toList());
    assertEquals(1, containerEntries.size());

    containerEntries.forEach(entry -> {
      assertNotNull(entry.getAccessRules());
      List<IAccessRule> accessRules = Arrays.asList(entry.getAccessRules());
      assertEquals(1, accessRules.size());
      accessRules.forEach(accessRule -> {
        assertEquals(IAccessRule.K_DISCOURAGED, accessRule.getKind());
        assertEquals("**/internal/**", accessRule.getPattern().toPortableString());
      });
    });
  }

  private void addAccessRulesToClasspathContainers(IJavaProject javaProject)
      throws JavaModelException, InterruptedException, CoreException {
    IClasspathDescriptor classpath = new ClasspathDescriptor(javaProject);

    List<IClasspathEntryDescriptor> containerEntries = classpath.getEntryDescriptors().stream()
        .filter(mavenClasspathEntryDescriptor())
        .collect(Collectors.toList());
    assertEquals(1, containerEntries.size());

    containerEntries.forEach(this::addAccessRule);

    List<IClasspathEntry> updatedEntries = classpath.getEntryDescriptors().stream().map(e -> e.toClasspathEntry())
        .collect(Collectors.toList());
    javaProject.setRawClasspath(updatedEntries.toArray(new IClasspathEntry[0]), monitor);
    waitForJobsToComplete();
  }

  private Predicate<IClasspathEntry> mavenClasspathEntry() {
    return entry -> entry.getEntryKind() == IClasspathEntry.CPE_CONTAINER
        && entry.getPath().toPortableString().equals(IClasspathManager.CONTAINER_ID);
  }

  private Predicate<IClasspathEntryDescriptor> mavenClasspathEntryDescriptor() {
    return entry -> entry.getEntryKind() == IClasspathEntry.CPE_CONTAINER
        && entry.getPath().toPortableString().equals(IClasspathManager.CONTAINER_ID);
  }

  private void addAccessRule(IClasspathEntryDescriptor entry) {
    entry.addAccessRule(JavaCore.newAccessRule(IPath.fromPortableString("**/internal/**"), IAccessRule.K_DISCOURAGED));
  }

  private IExecutionEnvironment getLatestExecutionEnvironment() {
    return Stream.of(JavaRuntime.getExecutionEnvironmentsManager().getExecutionEnvironments()).sorted((a, b) -> {
      double compA = Double.valueOf(a.getComplianceOptions().get(JavaCore.COMPILER_COMPLIANCE));
      double compB = Double.valueOf(b.getComplianceOptions().get(JavaCore.COMPILER_COMPLIANCE));
      return (int) (compB - compA);
    }).findFirst().orElse(null);
  }

  /**
   * The .classpath of the test project references junit through the M2_REPO variable, so the jar has to be in the
   * local repository itself. Resolving it can find it in the read-only fallback repository (maven.repo.local.tail)
   * instead, which leaves the local repository without it.
   */
  private static void installJUnitInLocalRepository() throws Exception {
    IMaven maven = MavenPlugin.getMaven();
    var artifact = maven.resolve("junit", "junit", "4.13.1", "jar", null, maven.getArtifactRepositories(), monitor);
    Path target = Path.of(maven.getLocalRepositoryPath(),
        maven.getArtifactPath("junit", "junit", "4.13.1", "jar", null));
    if(!Files.exists(target)) {
      Files.createDirectories(target.getParent());
      Files.copy(artifact.getFile().toPath(), target);
    }
  }
}
