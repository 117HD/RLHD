package rs117.hd.utils;

import java.time.LocalDateTime;
import java.util.Map;

@FunctionalInterface
public interface VariableSupplier {
	VariableSupplier TIME = name -> {
		LocalDateTime now = LocalDateTime.now();
		switch (name.toUpperCase()) {
			case "DATE": return now.getYear() * 10000 + now.getMonthValue() * 100 + now.getDayOfMonth();
			case "TIME": return now.getHour() * 100 + now.getMinute();
			case "YEAR": return now.getYear();
			case "MONTH": return now.getMonthValue();
			case "DAY": return now.getDayOfMonth();
			case "DAY_OF_YEAR": return now.getDayOfYear();
			case "DAY_OF_WEEK": return now.getDayOfWeek().getValue();
			default: return null;
		}
	};

	Object get(String name);

	default VariableSupplier proxy(VariableSupplier proxy) {
		return name -> {
			var value = proxy.get(name);
			if (value == null)
				return get(name);
			if (value instanceof String)
				return get((String) value);
			return value;
		};
	}

	default VariableSupplier aliases(Map<String, Object> aliases) {
		return proxy(aliases::get);
	}
}
