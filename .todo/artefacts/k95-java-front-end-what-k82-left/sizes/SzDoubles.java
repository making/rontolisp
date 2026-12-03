public class SzDoubles {
	public static void main(String[] args) {
		double[] values = { 0.5, 1e10, 1.0E-5, 123456789.125, 4.9E-324, 1.7976931348623157E308, -0.0, 100.0, 1e7, 9999999.0, 0.001, 0.0001, Double.NaN, Double.POSITIVE_INFINITY };
		StringBuilder out = new StringBuilder();
		for (double value : values) {
			out.append(value).append(' ').append((float) value).append(' ').append(String.valueOf(-value)).append('|');
		}
		System.out.println(out);
		System.out.println("half is " + (args.length + 0.5) + " " + Double.toString(1e21) + " " + Float.toString(1e-10f));
	}
}
