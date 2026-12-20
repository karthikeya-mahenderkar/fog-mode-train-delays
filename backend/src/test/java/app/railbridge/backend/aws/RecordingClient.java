package app.railbridge.backend.aws;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * A fake AWS SDK client: records every request and answers from a function. In SDK v2 every
 * client method is a default method; the "builder lambda" ones ({@code Consumer<Builder>}) build
 * the request and call the plain one, so we run those as normal and capture the finished request.
 */
final class RecordingClient {

    final List<Object> requests = new ArrayList<>();

    @SuppressWarnings("unchecked")
    <T> T create(Class<T> type, Function<Object, Object> answer) {
        InvocationHandler handler = (proxy, method, args) -> {
            if (method.isDefault() && args != null && args.length == 1 && args[0] instanceof Consumer<?>) {
                return InvocationHandler.invokeDefault(proxy, method, args);
            }
            if (isObjectMethod(method)) {
                return method.getName().equals("toString") ? "RecordingClient" : null;
            }
            Object request = args == null ? null : args[0];
            requests.add(request);
            return answer.apply(request);
        };
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }

    <R> R last(Class<R> type) {
        for (int i = requests.size() - 1; i >= 0; i--) {
            if (type.isInstance(requests.get(i))) {
                return type.cast(requests.get(i));
            }
        }
        throw new AssertionError("no " + type.getSimpleName() + " in " + requests);
    }

    private static boolean isObjectMethod(Method m) {
        return m.getName().equals("close") || m.getDeclaringClass() == Object.class
                || m.getName().equals("serviceName");
    }
}
