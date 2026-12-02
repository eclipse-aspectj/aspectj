# cache.idx test fixture

`cache.idx` is an index file as written by `SimpleCache.StoreableCachingMap` **before** it was given type
parameters and a pinned `serialVersionUID` (built from commit d2c8cb36e, whose computed serialVersionUID was
`-5700439274427193966L`). `SimpleCacheIndexTest.testIndexWrittenByEarlierVersionCanBeRead` deserializes it with the
current class, so a change to the serialized form (fields, class name, non-private members, UID) that would make
existing users' caches unreadable fails the build.

Contents: folder `/tmp/aj-cache-fixture`, entries `a.B` -> `/tmp/aj-cache-fixture/a.B` and `c.D` -> `IDEM`
(the "same bytes" marker). The folder is baked in, which is why the test reads the stream directly rather than
going through `init()` (which ignores an index written for another folder).

## Recreating it

Do not regenerate it with the current code: the point is that it stays in the old format. Only regenerate if the
format is deliberately changed (and then add a migration, not just a new fixture).

1. Check out the commit above (or any commit before the typing change) and build `weaver` and its dependencies.
2. Run a program that, via reflection on `org.aspectj.weaver.tools.cache.SimpleCache$StoreableCachingMap`:
   `init("/tmp/aj-cache-fixture", 0)` (static, package-private), then `put("a.B", new byte[]{1,2,3})` and
   `put("c.D", "IDEM".getBytes("UTF-8"))` on the returned map. With a storing timer of 0 the index is written on
   every put, to `/tmp/aj-cache-fixture/cache.idx`.
3. Copy that `cache.idx` here.
