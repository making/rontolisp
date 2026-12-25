package am.ik.rontolisp.testsupport;

/**
 * The declared-integer program pinned identically on the JVM and both WASM backends
 * ({@code .kb/declarations-type-checks.md}, "Declared integer ranges").
 */
public final class DeclaredIntegerProgram {

	private DeclaredIntegerProgram() {
	}

	/**
	 * Step32's parameters through a deftype, hash32's locals, lanes' long and its shift
	 * count, digit's (unsigned-byte 16) and a conjunction with fixnum are trusted; a
	 * fixnum alone proves no bound, so loose doubles a bignum. Java's int and long
	 * arithmetic, which is what the front end lowers to. A handler-case clause's variable
	 * is no outer binding of its name: not hc's raw e, not its celled k, not nd's
	 * declared n. Java's quotients: an int's, a long's under its mask and the exact one,
	 * each over MIN_VALUE / -1, and a zero divisor; qf's undeclared dividend takes the
	 * generic quotient. Rho's locals are a Keccak step's: c and d bound once, a, b and i
	 * reassigned, every tree over them alone. Sched is a message schedule over the arrays
	 * Java declares, its long[] read and stored as an int[] and a byte[] are; put64
	 * stores and reads Long.MIN_VALUE, nil's word in a packed array made of nil, as the
	 * word of one made of integers. Walk's loop reads and stores an array a callee widens
	 * under it, then one made of that integer; swap's exchanges its two arrays each
	 * round, and twice's first subscript assigns the variable its second read names.
	 * Mix's registers are a struct that is a packed vector, made of literals past the
	 * fixnum range and stored through its accessors a pair and two pairs at a time
	 * ({@link #ACCESSOR_STORES}). Xor-into steps its declared counts and subscripts by
	 * incf and decf, and stepped reads a local on both sides of an incf, a rotatef and a
	 * decf of it in one sum. Words' counters are loop's: one with no limit of its own
	 * beside one stepped by 4 from a declared start to a computed limit, one counting
	 * down to leave the loop at -1, and two stepped in parallel; their type-specs prove
	 * nothing, the last one's (integer 0 1) being false of the 2 it leaves the loop with.
	 * Beside's are the counters no trip count bounds: one stepped in a loop an outer one
	 * enters three times, one stepped by a trip that leaves before its counter is, one
	 * whose limit the body moves -- and a pair counting down that one does. Pick's case
	 * is over an unboxed local of 32 bits, a Java switch's selector: keys side by side
	 * its slot indexes, and keys far apart or past a fixnum it is compared with, the
	 * least and the greatest int and what wraps to a key among its values. Spans' lengths
	 * are compared, computed with and counted to, of a string, a list and a vector.
	 * Turns' are the low bits a consumer keeps: 32-bit rotations with their mask, read
	 * signed, of a masked sum and -- two of the same shifts, 39 bits wide -- without one;
	 * stores of what is wider than their element; and masks a shift down needs, the carry
	 * past bit 31 being what they drop, beside those it does not. Handed's parameter, its
	 * c and c's copy d are computed with and handed on, nothing assigning them, and its e
	 * is assigned and handed on oftener than it is computed with. The values are the
	 * interpreter's, a JDK's for the hash, the shifts, the masked quotients, rho and
	 * sched, and unbounded integers' for turns.
	 */
	public static final String PROGRAM = """
			(deftype int32 () '(signed-byte 32))
			(defun step32 (h c)
			  (declare (type int32 h c))
			  (%mask-signed-field 32 (+ (* 31 h) c)))
			(defun hash32 (s)
			  (let ((h 0) (i 0))
			    (declare (type (signed-byte 32) h i))
			    (loop while (< i (length s))
			          do (setq h (step32 h (char-code (char s i))))
			             (setq i (1+ i)))
			    h))
			(defun lanes (x k)
			  (declare (type (signed-byte 64) x) (type (integer 0 63) k))
			  (let ((y (%mask-signed-field 64 (* x 6364136223846793005))))
			    (declare (type (signed-byte 64) y))
			    (list y (ash y (- k)) (%mask-signed-field 64 (ash y k)) (logand y (lognot (ash 1 k))) (< y x))))
			(defun digit (c)
			  (declare (type (unsigned-byte 16) c))
			  (let ((d (- c 48)))
			    (declare (type (and fixnum (integer -48 65487)) d))
			    (if (< d 10) d (- d 7))))
			(defun loose (n)
			  (declare (type fixnum n))
			  (+ n n))
			(defun hc (n)
			  (let ((e 0) (k n))
			    (dotimes (i n) (setq e (logand (+ e i) 255)))
			    (let ((f (lambda () k)))
			      (list (handler-case (error "boom") (error (e) (princ-to-string e)))
			            (handler-case (list e) (:no-error (e) e))
			            (handler-case (error "cell") (error (k) (list (princ-to-string k) (funcall f))))))))
			(defun nd (n)
			  (declare (type (integer 0 100) n))
			  (handler-case (expt 2 n) (:no-error (n) (+ n 1))))
			(defun quot (a b c)
			  (declare (type (signed-byte 32) a b) (type (signed-byte 64) c))
			  (list (%mask-signed-field 32 (the (integer -2147483648 2147483648) (truncate a b)))
			        (%mask-signed-field 64 (truncate c b)) (truncate c b) (+ 1 (truncate c 7))))
			(defun qf (x) (+ 6 (truncate x 2)))
			(defun rho (lanes rounds)
			  (declare (type (signed-byte 32) rounds))
			  (let ((a (first lanes)) (b (second lanes)) (n rounds))
			    (declare (type (signed-byte 64) a b) (type (signed-byte 32) n))
			    (let ((i 0))
			      (declare (type (signed-byte 32) i))
			      (loop while (< i n)
			            do (let ((c (logxor a b)))
			                 (declare (type (signed-byte 64) c))
			                 (let ((d (logior (%mask-signed-field 64 (ash c 1)) (logand (ash c -63) 1))))
			                   (declare (type (signed-byte 64) d))
			                   (setq a (logxor d (logand (lognot c) b)))
			                   (setq b (%mask-signed-field 64 (+ b d)))))
			               (setq i (%mask-signed-field 32 (+ i 1)))))
			    (list a b (< a b))))
			(defun sched (w data k n)
			  (declare (type (or null (simple-array (signed-byte 64) (*))) w)
			           (type (or null (simple-array (unsigned-byte 8) (*))) data)
			           (type (or null (simple-array (unsigned-byte 32) (*))) k) (type (signed-byte 32) n))
			  (let ((i 0))
			    (declare (type (signed-byte 32) i))
			    (loop while (< i 4)
			          do (setf (aref w i) (logior (%mask-signed-field 64 (ash (%mask-signed-field 8 (aref data (* 2 i))) 56))
			                                      (logand (%mask-signed-field 8 (aref data (+ (* 2 i) 1))) 255)))
			             (setq i (%mask-signed-field 32 (+ i 1))))
			    (loop while (< i n)
			          do (setf (aref w i) (%mask-signed-field 64 (+ (the (signed-byte 64) (aref w (- i 4)))
			                                                         (* (the (signed-byte 64) (aref w (- i 1)))
			                                                            6364136223846793005))))
			             (setf (aref k (- i 4)) (%mask-signed-field 32 (the (signed-byte 64) (aref w i))))
			             (setq i (%mask-signed-field 32 (+ i 1))))
			    (list w k)))
			(defun put64 (w i x)
			  (declare (type (simple-array (signed-byte 64) (*)) w) (type (signed-byte 32) i) (type (signed-byte 64) x))
			  (setf (aref w i) x)
			  (+ (the (signed-byte 64) (aref w i)) 1))
			(defun poke (v i x) (setf (aref v i) x))
			(defun walk (w n)
			  (declare (type (simple-array (signed-byte 64) (*)) w) (type (signed-byte 32) n))
			  (let ((s 0) (i 0))
			    (declare (type (signed-byte 64) s) (type (signed-byte 32) i))
			    (loop while (< i n)
			          do (setq s (%mask-signed-field 64 (+ s (the (signed-byte 64) (aref w i)))))
			             (when (= i 0) (poke w 3 'x) (poke w 1 40) (poke w 3 5))
			             (setf (aref w i) (%mask-signed-field 64 (+ (the (signed-byte 64) (aref w i)) 1)))
			             (setq i (%mask-signed-field 32 (+ i 1))))
			    (list s w)))
			(defun swap (n)
			  (let ((u (make-array 3 :initial-element 1)) (v (make-array 3 :initial-element 10)) (s 0))
			    (declare (type (simple-array (signed-byte 64) (*)) u v) (type (signed-byte 64) s))
			    (dotimes (i n)
			      (setq s (%mask-signed-field 64 (+ s (the (signed-byte 64) (aref u (mod i 3))))))
			      (setf (aref v (mod i 3)) (%mask-signed-field 64 (+ (the (signed-byte 64) (aref v (mod i 3))) s)))
			      (rotatef u v))
			    (list s u v)))
			(defun twice (u v)
			  (let ((w u) (s 0))
			    (declare (type (simple-array (signed-byte 64) (*)) w) (type (signed-byte 64) s))
			    (dotimes (i 2)
			      (setq s (%mask-signed-field 64 (+ s (the (signed-byte 64) (aref w (progn (setq w v) 1)))
			                                        (the (signed-byte 64) (aref w 0))))))
			    s))
			(defstruct (regs3 (:type (vector (unsigned-byte 32))) (:constructor initial-regs3 ()))
			  (a 1) (b 4294967295) (c 3))
			(deftype regs3 () '(simple-array (unsigned-byte 32) (3)))
			(defun mix (regs k)
			  (declare (type regs3 regs) (type (unsigned-byte 32) k))
			  (setf (regs3-a regs) (logand (+ (regs3-a regs) k) 4294967295))
			  (setf (regs3-b regs) (logand (* (regs3-b regs) 3) 4294967295)
			        (regs3-c regs) (logxor (regs3-c regs) (regs3-a regs))))
			(defun xor-into (n a i b j out k)
			  (declare (type (simple-array (unsigned-byte 8) (*)) a b out) (type (integer 0 1000000) n i j k))
			  (loop until (< n 1)
			        do (setf (aref out k) (logxor (aref a i) (aref b j)))
			           (incf k)
			           (incf i 1)
			           (incf j 2)
			           (decf n))
			  (list n i j k out))
			(defun stepped (n)
			  (let ((i 0) (j 100))
			    (dotimes (k n) (setq i (+ i 1)) (setq j (+ j 1)))
			    (list (+ i (incf i) i) (+ i (progn (rotatef i j) i) i) (+ j (progn (decf j 2) j) j))))
			(defun words (block octets offset)
			  (declare (type (simple-array (unsigned-byte 32) (*)) block)
			           (type (simple-array (unsigned-byte 8) (*)) octets) (type (integer 0 1000) offset))
			  (loop for i of-type (integer 0 2) from 0
			        for j of-type (integer 0 1008) from offset to (+ offset 7) by 4
			        do (setf (aref block i) (logior (ash (aref octets j) 24) (ash (aref octets (+ j 1)) 16)
			                                        (ash (aref octets (+ j 2)) 8) (aref octets (+ j 3)))))
			  (list (loop for k of-type (integer -1 1) downfrom 1 to 0 sum (aref block k))
			        (loop for k of-type (integer 0 1) from 0 below 2 and m fixnum from 1 collect (- (aref block k) m))))
			(defun beside (v start end)
			  (declare (type (simple-array t (*)) v) (type (integer 0 100) start end))
			  (list (loop for i from start below end for k downfrom 10 by 2 sum (* k (aref v i)))
			        (let ((s 0))
			          (dotimes (r 3)
			            (let ((p start))
			              (while (< p end) (setq s (+ s 1)) (setq p (+ p 2)))))
			          s)
			        (let ((s 0) (p start))
			          (dotimes (r 4)
			            (block out
			              (while (< p end) (setq s (+ s 5)) (when (evenp r) (return-from out nil)) (setq p (+ p 1)))))
			          (list s p))
			        (let ((s 0))
			          (let ((p start))
			            (let ((l end))
			              (while (< p l) (setq s (+ s 1)) (when (< l 12) (setq l (+ l 1))) (setq p (+ p 1)))))
			          s)
			        (let ((s 100))
			          (let ((p end))
			            (while (> p start) (setq s (- s 3)) (setq p (- p 2)))
			            (list s p)))))
			(defun pick (x)
			  (let ((v (%mask-signed-field 32 x)))
			    (+ v
			       (case v (0 10) (1 11) (2 12) (3 13) (5 15) (6 16) (t -1))
			       (case v (-2147483648 1) (-70000 2) (70000 3) (2147483647 4) (t 0)))))
			(defun spans (s v)
			  (let ((n 0))
			    (dotimes (i (length s)) (setq n (+ n i)))
			    (list (= (length s) 0) (- (length s) 1) (< (length v) (length s)) n
			          (let ((m 0)) (loop for j from 0 below (length v) do (setq m (+ m (aref v j)))) m))))
			(defun turns (x y)
			  (declare (type (unsigned-byte 32) x y))
			  (let ((w (make-array 4 :element-type '(unsigned-byte 32)))
			        (o (make-array 3 :element-type '(unsigned-byte 8))))
			    (setf (aref w 0) (logior (ash x 7) (ash x -25)))
			    (setf (aref w 1) (logand (+ (logand (* x y) 4294967295) y) 4294967295))
			    (setf (aref w 2) (- (%mask-signed-field 32 y) x))
			    (setf (aref w 3) (ash (* x y y) -8))
			    (setf (aref o 0) (ash (logand (+ x y) 4294967295) -28))
			    (setf (aref o 1) (logand (- x) 255))
			    (setf (aref o 2) (ash x -31))
			    (list (logior (logand (ash x 1) 4294967295) (ash x -31))
			          (logxor (ash x -1) (%mask-signed-field 32 (ash x 31)))
			          (logior (ash (logand (+ x y) 4294967295) -20) (logand (ash (+ x y) 12) 4294967295))
			          (logior (ash x 7) (ash x -25))
			          (logand (ash (logand (+ x y) 4294967295) -4) 1023)
			          (logand (ash (+ x y) -4) 4294967295)
			          (%mask-signed-field 32 (logand x 4294967295))
			          w o)))
			(defun handed (a l)
			  (declare (type (signed-byte 32) a))
			  (let ((c (second l)) (e 0))
			    (declare (type (signed-byte 64) c e))
			    (let ((d c))
			      (declare (type (signed-byte 64) d))
			      (dotimes (i 2)
			        (setq e (%mask-signed-field 64 (+ (* e 31) c)))
			        (push e l)
			        (push (list e i) l))
			      (list a (+ a 1) (- a 1) (list a c) c (+ c 1) (- c 1) (list d d) (+ d 2) (- d 2) l))))
			(print (hash32 "the quick brown fox jumps over the lazy dog"))
			(print (lanes 9223372036854775807 3))
			(print (lanes -9223372036854775808 63))
			(print (mapcar #'digit '(48 57 65 70)))
			(print (loose (expt 2 70)))
			(print (hc 5))
			(print (nd 70))
			(print (quot -2147483648 -1 -9223372036854775808))
			(print (quot 7 -2 -7))
			(print (handler-case (quot 1 0 1) (division-by-zero () :zero)))
			(print (list (qf 7.5) (qf 7/2) (qf (expt 2 70))))
			(print (rho (list 1 2) 0))
			(print (rho (list 6364136223846793005 -9223372036854775807) 24))
			(print (sched (make-array 8 :initial-element 0)
			              (make-array 8 :element-type '(unsigned-byte 8) :initial-contents '(1 255 128 7 0 0 254 9))
			              (make-array 4 :element-type '(unsigned-byte 32)) 8))
			(print (let ((w (make-array 2 :initial-element 0)))
			         (list (put64 w 0 9223372036854775806) (put64 w 1 -9223372036854775808) (put64 w 0 3) w)))
			(print (walk (make-array 4 :initial-element 1) 4))
			(print (walk (make-array 4 :initial-element -9223372036854775808) 3))
			(print (swap 5))
			(print (twice (make-array 2 :initial-element 1) (make-array 2 :initial-element 10)))
			(print (let ((r (initial-regs3))) (list (mix r 4000000000) (mix r 4000000000) r (initial-regs3))))
			(print (xor-into 3 (make-array 4 :element-type '(unsigned-byte 8) :initial-contents '(1 2 3 255))
			                 1 (make-array 6 :element-type '(unsigned-byte 8) :initial-contents (list 16 32 64 128 0 255))
			                 0 (make-array 5 :element-type '(unsigned-byte 8)) 2))
			(print (stepped 3))
			(print (words (make-array 2 :element-type '(unsigned-byte 32))
			              (make-array 9 :element-type '(unsigned-byte 8) :initial-contents '(1 2 3 4 5 6 7 8 9)) 1))
			(print (beside (vector 1 2 3 4 5 6 7 8 9 10 11 12) 2 9))
			(print (mapcar #'pick (list 0 1 4 6 7 -1 70000 -70000 2147483647 -2147483648 4294967296 4294967301)))
			(print (list (spans "" (vector)) (spans "abcd" (vector 1 2 3)) (spans (list 1 2) (vector 5))))
			(print (turns 2147483649 4294967295))
			(print (turns 4294967295 4294967295))
			(print (turns 305419896 0))
			(print (handed 2147483647 (list 1 -9223372036854775808)))
			(print (handed -2147483648 (list 1 4294967296)))
			(print (handed 5 (list 1 7)))
			""";

	/** Mix's stores as {@link #PROGRAM} writes them: through the struct's accessors. */
	public static final String ACCESSOR_STORES = """
			  (setf (regs3-a regs) (logand (+ (regs3-a regs) k) 4294967295))
			  (setf (regs3-b regs) (logand (* (regs3-b regs) 3) 4294967295)
			        (regs3-c regs) (logxor (regs3-c regs) (regs3-a regs))))
			""";

	/**
	 * The stores {@link #ACCESSOR_STORES} are: each an element of the declared vector, a
	 * pair at a time. A backend compiles the two spellings to the same bytes, neither
	 * asking whether the vector is a string.
	 */
	public static final String ELEMENT_STORES = """
			  (setf (aref regs 0) (logand (+ (regs3-a regs) k) 4294967295))
			  (setf (aref regs 1) (logand (* (regs3-b regs) 3) 4294967295))
			  (setf (aref regs 2) (logxor (regs3-c regs) (regs3-a regs))))
			""";

	/** What {@link #PROGRAM} prints. */
	public static final String EXPECTED = """
			-2082818701
			(2859235813007982803 357404476625997850 4427142430354310808 2859235813007982803 T)
			(-9223372036854775808 -1 0 -18446744073709551616 NIL)
			(0 9 10 15)
			2361183241434822606848
			("boom" (10) ("cell" 5))
			1180591620717411303425
			(-2147483648 -9223372036854775808 9223372036854775808 -1317624576693539400)
			(-3 3 3 0)
			:ZERO
			(9 7 590295810358705651718)
			(1 2 T)
			(-4678252771848532188 -4437309255459745240 T)
			(#(72057594037928191 -9223372036854775801 0 -144115188075855863 -4476132075883103852 9222974912752700171 4872450367180449263 -380189227759289332) #(2973858196 1459014411 696460783 1677343756))
			(9223372036854775807 -9223372036854775807 4 #(3 -9223372036854775808))
			(47 #(2 41 2 6))
			(40 #(-9223372036854775807 41 -9223372036854775807 5))
			(35 #(11 45 22) #(24 12 1))
			31
			(4000000002 851277827 #(3705032705 4294967287 851277827) #(1 4294967295 3))
			(0 4 6 5 #(0 0 18 67 255))
			(11 210 8)
			(134876174 (33752068 101124103))
			(112 12 (40 9) 10 (88 1))
			(10 12 3 22 6 -2 70002 -69999 2147483650 -2147483648 10 20)
			((T -1 NIL 0 0) (NIL 3 T 6 6) (NIL 1 T 1 5))
			(3 -1073741824 2048 274877907136 0 402653184 -2147483647 #(192 2147483646 2147483646 4269801472) #(8 255 1))
			(4294967295 -1 4294963199 549755813887 1023 536870911 -1 #(4294967295 0 0 50331647) #(15 1 1))
			(610839792 152709948 1164411171 39093746697 359 19088743 305419896 #(439041033 0 3989547400 0) #(1 136 0))
			(2147483647 2147483648 2147483646 (2147483647 -9223372036854775808) -9223372036854775808 -9223372036854775807 -9223372036854775809 (-9223372036854775808 -9223372036854775808) -9223372036854775806 -9223372036854775810 ((0 1) 0 (-9223372036854775808 0) -9223372036854775808 1 -9223372036854775808))
			(-2147483648 -2147483647 -2147483649 (-2147483648 4294967296) 4294967296 4294967297 4294967295 (4294967296 4294967296) 4294967298 4294967294 ((137438953472 1) 137438953472 (4294967296 0) 4294967296 1 4294967296))
			(5 6 4 (5 7) 7 8 6 (7 7) 9 5 ((224 1) 224 (7 0) 7 1 7))""";

}
