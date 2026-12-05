;; Written here: what wasi:sockets/ip-name-lookup answers under wasmtime run, with and
;; without -S allow-ip-name-lookup=y (sockets.wit is the eval/ resource beside it).
(rontolisp:wit-import "sockets.wit" :interface "wasi:sockets/ip-name-lookup@0.3.0" :package dns)
(dolist (name '("localhost" "::1" "127.0.0.1" "[::1]" "0:0:0:0:0:0:0:1" "fe80::1%1" "::ffff:1.2.3.4" "1.2.3" "no-such-host.invalid" "ip6-localhost" "a b" ""))
  (format t "~S -> ~S~%" name
          (handler-case (rontolisp::%future-force (dns:resolve-addresses name))
            (error (c) (format nil "error ~A" c)))))
