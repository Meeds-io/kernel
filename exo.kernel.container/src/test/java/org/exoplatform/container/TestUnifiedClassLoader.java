/**
 * This file is part of the Meeds project (https://meeds.io/).
 *
 * Copyright (C) 2020 - 2025 Meeds Association contact@meeds.io
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301, USA.
 */
package org.exoplatform.container;

import junit.framework.TestCase;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Created by The eXo Platform SAS
 * Author : Nicolas Filotto 
 *          nicolas.filotto@exoplatform.com
 * 24 sept. 2009  
 */
public class TestUnifiedClassLoader extends TestCase
{

   public void testConstructor()
   {
      try
      {
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode();
         fail("An IllegalArgumentException is expected");
      }
      catch (IllegalArgumentException e)
      {
      }
      try
      {
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(new ClassLoader[0]);
         fail("An IllegalArgumentException is expected");
      }
      catch (IllegalArgumentException e)
      {
      }      
   }
   
   public void testGetResource() throws Exception
   {
      UnifiedClassLoader mcl =
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(new ClassLoader[]{new MockClassLoader(null, null),
            new MockClassLoader(null, null)});
      assertNull(mcl.getResource(null));
      URL result = new URL("file:///foo");
      
      mcl =
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(new ClassLoader[]{new MockClassLoader(null, null),
            new MockClassLoader(result, null)});
      assertEquals(result, mcl.getResource(null));

      mcl =
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(new ClassLoader[]{new MockClassLoader(result, null),
            new MockClassLoader(null, null)});
      assertEquals(result, mcl.getResource(null));

      mcl =
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(new ClassLoader[]{
            new MockClassLoader(new URL("file:///foo2"), null), new MockClassLoader(result, null)});
      assertEquals(result, mcl.getResource(null));
   }
   
   public void testGetResources() throws Exception
   {
      UnifiedClassLoader mcl =
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(new ClassLoader[]{
            new MockClassLoader(null, Collections.enumeration(new ArrayList<URL>())),
            new MockClassLoader(null, Collections.enumeration(new ArrayList<URL>()))});
      Enumeration<URL> eResult = mcl.getResources(null);
      assertNotNull(eResult);
      assertFalse(eResult.hasMoreElements());
      mcl =
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(new ClassLoader[]{new MockClassLoader(null, null),
            new MockClassLoader(null, null)});
      eResult = mcl.getResources(null);
      assertNotNull(eResult);
      assertFalse(eResult.hasMoreElements());
      final URL result = new URL("file:///foo");
      mcl =
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(new ClassLoader[]{
            new MockClassLoader(null, Collections.enumeration(Arrays.asList(result))),
            new MockClassLoader(null, Collections.enumeration(new ArrayList<URL>()))});
      eResult = mcl.getResources(null);
      assertNotNull(eResult);
      assertTrue(eResult.hasMoreElements());
      assertEquals(result, eResult.nextElement());
      assertFalse(eResult.hasMoreElements());
      mcl =
         UnifiedClassLoader
            .createUnifiedClassLoaderInPrivilegedMode(new ClassLoader[]{
               new MockClassLoader(null, Collections.enumeration(Arrays.asList(result))),
               new MockClassLoader(null, null)});
      eResult = mcl.getResources(null);
      assertNotNull(eResult);
      assertTrue(eResult.hasMoreElements());
      assertEquals(result, eResult.nextElement());
      assertFalse(eResult.hasMoreElements());
      mcl =
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(new ClassLoader[]{
            new MockClassLoader(null, Collections.enumeration(new ArrayList<URL>())),
            new MockClassLoader(null, Collections.enumeration(Arrays.asList(result)))});
      eResult = mcl.getResources(null);
      assertNotNull(eResult);
      assertTrue(eResult.hasMoreElements());
      assertEquals(result, eResult.nextElement());
      assertFalse(eResult.hasMoreElements());
      mcl =
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(new ClassLoader[]{new MockClassLoader(null, null),
            new MockClassLoader(null, Collections.enumeration(Arrays.asList(result)))});
      eResult = mcl.getResources(null);
      assertNotNull(eResult);
      assertTrue(eResult.hasMoreElements());
      assertEquals(result, eResult.nextElement());
      assertFalse(eResult.hasMoreElements());
      final URL result1 = new URL("file:///foo");
      mcl =
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(new ClassLoader[]{
            new MockClassLoader(null, Collections.enumeration(Arrays.asList(result))),
            new MockClassLoader(null, Collections.enumeration(Arrays.asList(result1)))});
      eResult = mcl.getResources(null);
      assertNotNull(eResult);
      assertTrue(eResult.hasMoreElements());
      assertEquals(result, eResult.nextElement());
      assertFalse(eResult.hasMoreElements());
      final URL result2 = new URL("file:///foo2");
      mcl =
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(new ClassLoader[]{
            new MockClassLoader(null, Collections.enumeration(Arrays.asList(result))),
            new MockClassLoader(null, Collections.enumeration(Arrays.asList(result2)))});
      eResult = mcl.getResources(null);
      assertNotNull(eResult);
      assertTrue(eResult.hasMoreElements());
      assertEquals(result, eResult.nextElement());
      assertTrue(eResult.hasMoreElements());
      assertEquals(result2, eResult.nextElement());
      assertFalse(eResult.hasMoreElements());
   }

   public void testAMissingResourceIsSearchedOnceInTheSharedParent() throws Exception
   {
      ParentClassLoader parent = new ParentClassLoader();
      UnifiedClassLoader unified = UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(
         new WebappClassLoader(parent), new WebappClassLoader(parent), new WebappClassLoader(parent));

      assertNull(unified.getResource("missing"));
      assertEquals(Arrays.asList("missing"), parent.searches);

      parent.searches.clear();
      assertFalse(unified.getResources("missing").hasMoreElements());
      assertEquals(Arrays.asList("missing"), parent.searches);
   }

   public void testEachParentIsSearched() throws Exception
   {
      ParentClassLoader parent = new ParentClassLoader();
      ParentClassLoader otherParent = new ParentClassLoader("in-other-parent");
      UnifiedClassLoader unified = UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(
         new WebappClassLoader(otherParent), new WebappClassLoader(parent), new WebappClassLoader(parent));

      assertEquals(otherParent.getResource("in-other-parent"), unified.getResource("in-other-parent"));
      assertEquals(Arrays.asList(otherParent.getResource("in-other-parent")),
         Collections.list(unified.getResources("in-other-parent")));
   }

   /**
    * A {@link ClassLoader} that isn't an {@link URLClassLoader} can't be asked for its own
    * resources only: it is asked with its parent, even when that parent was already searched.
    */
   public void testAnotherKindOfClassLoaderIsAlwaysAskedInFull() throws Exception
   {
      ParentClassLoader parent = new ParentClassLoader();
      URL result = new URL("file:///foo");
      ClassLoader other = new ClassLoader(parent)
      {
         @Override
         protected URL findResource(String name)
         {
            return result;
         }
      };
      UnifiedClassLoader unified =
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(other, new WebappClassLoader(parent));

      assertEquals(result, unified.getResource("foo"));
      assertEquals(Arrays.asList("foo", "foo"), parent.searches);
   }

   /**
    * Another kind of {@link ClassLoader} can hide the resources of its parent: that parent isn't
    * searched yet for the web applications.
    */
   public void testTheParentHiddenByAnotherKindOfClassLoaderIsStillSearched() throws Exception
   {
      ParentClassLoader parent = new ParentClassLoader("foo");
      ClassLoader hiding = new ClassLoader(parent)
      {
         @Override
         public URL getResource(String name)
         {
            return null;
         }
      };
      UnifiedClassLoader unified =
         UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(new WebappClassLoader(parent), hiding);

      assertEquals(parent.getResource("foo"), unified.getResource("foo"));
   }

   /**
    * The same resources, in the same order, as when each {@link ClassLoader} is asked in turn with
    * its parent, whether a web application gives the priority to its own files, as it does by
    * default, or to its parent.
    */
   public void testTheResultIsTheOneOfEachClassLoaderAskedInTurn() throws Exception
   {
      String[] names = {"parent", "low", "middle", "high", "parent-low", "parent-high", "low-high", "everywhere", "missing"};
      for (boolean lowParentFirst : new boolean[] {false, true})
      {
         for (boolean highParentFirst : new boolean[] {false, true})
         {
            ParentClassLoader parent = new ParentClassLoader("parent", "parent-low", "parent-high", "everywhere");
            ClassLoader[] cls = {
               new WebappClassLoader(parent, lowParentFirst, "low", "parent-low", "low-high", "everywhere"),
               new WebappClassLoader(parent, false, "middle", "everywhere"),
               new WebappClassLoader(parent, highParentFirst, "high", "parent-high", "low-high", "everywhere")};
            UnifiedClassLoader unified = UnifiedClassLoader.createUnifiedClassLoaderInPrivilegedMode(cls);
            for (String name : names)
            {
               URL first = null;
               for (int i = cls.length - 1; i >= 0 && first == null; i--)
               {
                  first = cls[i].getResource(name);
               }
               Set<URL> all = new LinkedHashSet<URL>();
               for (ClassLoader cl : cls)
               {
                  all.addAll(Collections.list(cl.getResources(name)));
               }
               assertEquals(name, first, unified.getResource(name));
               assertEquals(name, new ArrayList<URL>(all), Collections.list(unified.getResources(name)));
            }
         }
      }
   }

   /** The libraries of the server, which counts the searches */
   private static class ParentClassLoader extends ClassLoader
   {

      private final List<String> searches = new ArrayList<String>();

      private final List<String> names;

      private ParentClassLoader(String... names)
      {
         super(null);
         this.names = Arrays.asList(names);
      }

      @Override
      protected URL findResource(String name)
      {
         searches.add(name);
         return names.contains(name) ? url(this, name) : null;
      }

      @Override
      protected Enumeration<URL> findResources(String name)
      {
         URL url = findResource(name);
         return Collections.enumeration(url == null ? Collections.<URL>emptyList() : Arrays.asList(url));
      }
   }

   /** Searches as the {@link ClassLoader} of a web application does: its own files first by default */
   private static class WebappClassLoader extends URLClassLoader
   {

      private final boolean parentFirst;

      private final List<String> names;

      private WebappClassLoader(ClassLoader parent)
      {
         this(parent, false);
      }

      private WebappClassLoader(ClassLoader parent, boolean parentFirst, String... names)
      {
         super(new URL[0], parent);
         this.parentFirst = parentFirst;
         this.names = Arrays.asList(names);
      }

      @Override
      public URL getResource(String name)
      {
         URL own = findResource(name);
         URL inherited = parentFirst || own == null ? getParent().getResource(name) : null;
         return inherited == null ? own : inherited;
      }

      @Override
      public Enumeration<URL> getResources(String name) throws IOException
      {
         List<URL> urls = Collections.list(findResources(name));
         urls.addAll(parentFirst ? 0 : urls.size(), Collections.list(getParent().getResources(name)));
         return Collections.enumeration(urls);
      }

      @Override
      public URL findResource(String name)
      {
         return names.contains(name) ? url(this, name) : null;
      }

      @Override
      public Enumeration<URL> findResources(String name)
      {
         URL url = findResource(name);
         return Collections.enumeration(url == null ? Collections.<URL>emptyList() : Arrays.asList(url));
      }
   }

   private static URL url(ClassLoader owner, String name)
   {
      try
      {
         return new URL("file:///" + System.identityHashCode(owner) + "/" + name);
      }
      catch (java.net.MalformedURLException e)
      {
         throw new IllegalStateException(e);
      }
   }

   private static class MockClassLoader extends ClassLoader
   {

      private final URL getResourceResult;

      private final Enumeration<URL> getResourcesResult;

      private MockClassLoader(URL getResourceResult, Enumeration<URL> getResourcesResult)
      {
         this.getResourceResult = getResourceResult;
         this.getResourcesResult = getResourcesResult;
      }

      @Override
      public URL getResource(String name)
      {
         return getResourceResult;
      }

      @Override
      public Enumeration<URL> getResources(String name)
      {
         return getResourcesResult;
      }
   }
}
