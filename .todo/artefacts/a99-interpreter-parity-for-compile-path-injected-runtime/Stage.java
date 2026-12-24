import am.ik.rontolisp.testsupport.CorpusFixtures;

public class Stage {
	public static void main(String[] a) throws Exception {
		for (String d : a) {
			java.nio.file.Path p = java.nio.file.Path.of(d);
			java.nio.file.Files.createDirectories(p);
			CorpusFixtures.stageAll(p);
		}
	}
}
