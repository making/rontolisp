;; Written here: whether wasmtime serve instantiates a handler importing
;; wasi:sockets/ip-name-lookup (sockets.wit is the eval/ resource beside it).
(rontolisp:wit-import "sockets.wit" :interface "wasi:sockets/ip-name-lookup@0.3.0" :package dns)
(defun handle (env)
  (let ((r (handler-case (rontolisp::%future-force (dns:resolve-addresses "localhost"))
             (error (c) (format nil "error ~A" c)))))
    (list 200 '(:content-type "text/plain") (list (format nil "~S~%" r)))))
(rontolisp:http-handler 'handle 8080)
