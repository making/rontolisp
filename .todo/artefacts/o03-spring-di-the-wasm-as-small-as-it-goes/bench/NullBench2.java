// Dereferences with little behind them: a string's length and a character, each through a reference no test proved.
public class NullBench2 {

	static int total(String[] words, int rounds) {
		int n = 0;
		for (int r = 0; r < rounds; r++) {
			for (int i = 0; i < words.length; i++) {
				String w = words[i];
				n += w.length();
				n += w.charAt(0);
			}
		}
		return n;
	}

	// dereferences that run once: the sites that make a shared null test pay
	static int cold(String a, String b, String c) {
		int t = 0;
		t += a.length() + b.length() + c.length() + a.hashCode() + b.hashCode() + c.hashCode();
		t += a.indexOf('x') + b.indexOf('y') + c.indexOf('z') + a.lastIndexOf('x') + b.lastIndexOf('y');
		t += a.compareTo(b) + b.compareTo(c) + c.compareTo(a) + a.trim().length() + b.trim().length();
		t += a.toUpperCase().length() + b.toUpperCase().length() + c.toUpperCase().length();
		t += a.concat(b).length() + b.concat(c).length() + c.concat(a).length();
		t += a.substring(1).length() + b.substring(1).length() + c.substring(1).length();
		return t;
	}

	public static void main(String[] args) {
		String[] words = new String[1000];
		for (int i = 0; i < words.length; i++) {
			words[i] = "word" + i;
		}
		int n = total(words, 30000);
		n += cold(words[1], words[2], words[3]);
		System.out.println(n);
	}

}
