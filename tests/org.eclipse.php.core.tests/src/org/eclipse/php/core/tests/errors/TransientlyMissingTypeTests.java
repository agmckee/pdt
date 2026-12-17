/*******************************************************************************
 * Copyright (c) 2026 Eclipse PDT contributors and others.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 *******************************************************************************/
package org.eclipse.php.core.tests.errors;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.dltk.core.DLTKCore;
import org.eclipse.dltk.core.IModelElement;
import org.eclipse.dltk.core.ISourceModule;
import org.eclipse.dltk.core.ModelException;
import org.eclipse.dltk.internal.core.ModelElement;
import org.eclipse.dltk.internal.core.SourceType;
import org.eclipse.php.core.tests.TestUtils;
import org.eclipse.php.core.tests.TestUtils.ColliderType;
import org.eclipse.php.internal.core.typeinference.PHPModelUtils;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

/**
 * During a parallel build, DLTK can report a type that exists as not present
 * for a moment: <code>getElementInfo()</code> finds the type uncached, then
 * finds its file already opened by another thread, and so opens nothing and
 * finds nothing. Asked again, the type exists. Such a moment must not make a
 * type look as if it had no members.
 */
public class TransientlyMissingTypeTests {

	private static IProject project;
	private static ISourceModule module;

	@BeforeClass
	public static void createModule() throws Exception {
		TestUtils.disableColliders(ColliderType.ALL);
		project = TestUtils.createProject("TransientlyMissingTypeTests");
		IFile file = TestUtils.createFile(project, "a.php", "<?php class A { public $f; function m() {} }");
		TestUtils.waitForIndexer();
		module = DLTKCore.createSourceModuleFrom(file);
	}

	@AfterClass
	public static void deleteModule() throws Exception {
		TestUtils.deleteProject(project);
		TestUtils.enableColliders(ColliderType.ALL);
	}

	@Before
	public void closeModule() throws Exception {
		((ModelElement) module).close();
	}

	/**
	 * What the workaround is for: DLTK itself reports the type as missing.
	 * When this fails, DLTK re-checks its cache, and
	 * <code>PHPModelUtils.exists(IType)</code> can go.
	 */
	@Test
	public void dltkReportsATypeWhoseFileIsOpenedMeanwhileAsMissing() {
		RacingType type = new RacingType("A");
		assertFalse(type.exists());
		assertTrue(type.raced);
		assertTrue(type.exists());
	}

	@Test
	public void aTypeWhoseFileIsOpenedMeanwhileKeepsItsMethods() throws Exception {
		RacingType type = new RacingType("A");
		assertEquals(List.of("m"), names(PHPModelUtils.getTypeMethod(type, "", false)));
		assertTrue(type.raced);
	}

	@Test
	public void aTypeWhoseFileIsOpenedMeanwhileKeepsItsFields() throws Exception {
		RacingType type = new RacingType("A");
		assertEquals(List.of("$f"), names(PHPModelUtils.getTypeField(type, "", false)));
		assertTrue(type.raced);
	}

	@Test
	public void aMissingTypeHasNoMembers() throws Exception {
		RacingType type = new RacingType("Missing");
		assertEquals(List.of(), names(PHPModelUtils.getTypeMethod(type, "", false)));
		assertEquals(List.of(), names(PHPModelUtils.getTypeField(type, "", false)));
	}

	private static List<String> names(IModelElement[] elements) {
		List<String> names = new ArrayList<>();
		for (IModelElement element : elements) {
			names.add(element.getElementName());
		}
		return names;
	}

	/**
	 * A type of {@link TransientlyMissingTypeTests#module} that loses the race
	 * in DLTK's model once, without a second thread:
	 * <code>getElementInfo()</code> calls <code>createElementInfo()</code> after
	 * it has found the type uncached and before it checks whether the file is
	 * open, so opening the file there does what another thread does in a
	 * parallel build.
	 */
	private static final class RacingType extends SourceType {
		boolean raced;

		RacingType(String name) {
			super((ModelElement) module, name);
		}

		@Override
		protected Object createElementInfo() {
			if (!raced) {
				raced = true;
				try {
					((ModelElement) getSourceModule()).getElementInfo();
				} catch (ModelException e) {
					throw new IllegalStateException(e);
				}
			}
			return super.createElementInfo();
		}
	}
}
