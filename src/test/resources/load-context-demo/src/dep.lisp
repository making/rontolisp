;; Read with the features of its own .asd, of the .asd that depends on it, and of what
;; the definition of the next dependency needs.
(defparameter *dep-read*
  (list #+lc-demo-above :above
        #+lc-demo-below :below
        #+lc-demo-dep :dep
        #+lc-demo-tool :tool))
