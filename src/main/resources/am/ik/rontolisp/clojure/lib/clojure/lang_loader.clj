;; clojure.lang.Compiler/LOADER and clojure.lang.RT's class loaders: loaded into
;; the namespace where a program first names one, so a program naming only the
;; namespace's classes carries no dynamic var of it. Written for this front end
;; from what clj 1.12.6 answers: LOADER is a dynamic var holding a class
;; loader, RT/baseLoader the loader it is bound to, and RT/makeClassLoader a
;; loader below that one. No class is defined at run time here, so no loader is
;; made: outside a binding of LOADER both answer the thread's context class
;; loader, which the shipped clojure.reflect reads classes through too.

(def ^:dynamic Compiler-LOADER
  "clojure.lang.Compiler/LOADER: the class loader a binding holds, nil outside
  one (the oracle's holds its REPL's loader)."
  nil)

(defn RT-baseLoader
  "clojure.lang.RT/baseLoader: the loader LOADER is bound to, else the thread's
  context class loader."
  []
  (or Compiler-LOADER (.getContextClassLoader (Thread/currentThread))))

(defn RT-makeClassLoader
  "clojure.lang.RT/makeClassLoader: the base loader itself, where the oracle
  makes a DynamicClassLoader below it."
  []
  (RT-baseLoader))
