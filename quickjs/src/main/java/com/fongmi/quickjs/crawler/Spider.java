package com.fongmi.quickjs.crawler;

import android.content.Context;

import com.fongmi.quickjs.bean.Res;
import com.fongmi.quickjs.method.Console;
import com.fongmi.quickjs.method.Global;
import com.fongmi.quickjs.method.Local;
import com.fongmi.quickjs.utils.Async;
import com.fongmi.quickjs.utils.JSUtil;
import com.fongmi.quickjs.utils.Module;
import com.github.catvod.utils.Asset;
import com.github.catvod.utils.Json;
import com.github.catvod.utils.UriUtil;
import com.github.catvod.utils.Util;
import com.whl.quickjs.wrapper.JSArray;
import com.whl.quickjs.wrapper.JSObject;
import com.whl.quickjs.wrapper.QuickJSContext;

import org.json.JSONArray;

import java.io.ByteArrayInputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import dalvik.system.DexClassLoader;

public class Spider extends com.github.catvod.crawler.Spider {

    /**
     * The main context remains single-threaded for category/home/player calls. Proxy requests
     * use a small pool of independent contexts so one JS image decrypt does not serialize every
     * other image request. Each worker owns its context and executor; JS objects never cross a
     * worker boundary.
     */
    private static final int PROXY_WORKER_COUNT = 2;

    private final ExecutorService executor;
    private final DexClassLoader dex;
    private final String api;

    private QuickJSContext ctx;
    private JSObject jsObject;
    private Global global;
    private boolean cat;
    private volatile ProxyContextPool proxyPool;
    private String extend;

    public Spider(String api, DexClassLoader dex) {
        this.executor = Executors.newSingleThreadExecutor();
        this.api = api;
        this.dex = dex;
    }

    private <T> Future<T> submit(Callable<T> callable) {
        return executor.submit(callable);
    }

    private Object call(String func, Object... args) throws Exception {
        return submit(() -> Async.run(jsObject, func, args)).get().get();
    }

    @Override
    public void init(Context context, String extend) throws Exception {
        this.extend = extend;
        initializeJS();
        call("init", submit(() -> getExt(extend, ctx, cat)).get());
        initializeProxyPool(extend);
    }

    @Override
    public String homeContent(boolean filter) throws Exception {
        return (String) call("home", filter);
    }

    @Override
    public String homeVideoContent() throws Exception {
        return (String) call("homeVod");
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) throws Exception {
        JSObject obj = submit(() -> JSUtil.toObject(ctx, extend)).get();
        return (String) call("category", tid, pg, filter, obj);
    }

    @Override
    public String detailContent(List<String> ids) throws Exception {
        return (String) call("detail", ids.get(0));
    }

    @Override
    public String searchContent(String key, boolean quick) throws Exception {
        return (String) call("search", key, quick);
    }

    @Override
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        return (String) call("search", key, quick, pg);
    }

    @Override
    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        JSArray array = submit(() -> JSUtil.toArray(ctx, vipFlags)).get();
        return (String) call("play", flag, id, array);
    }

    @Override
    public String liveContent(String url) throws Exception {
        return (String) call("live", url);
    }

    @Override
    public boolean manualVideoCheck() throws Exception {
        return (Boolean) call("sniffer");
    }

    @Override
    public boolean isVideoFormat(String url) throws Exception {
        return (Boolean) call("isVideo", url);
    }

    @Override
    public Object[] proxy(Map<String, String> params) throws Exception {
        ProxyContextPool pool = proxyPool;
        if (pool != null) return pool.proxy(params);
        return proxyMain(params);
    }

    @Override
    public String action(String action) throws Exception {
        return (String) call("action", action);
    }

    @Override
    public void destroy() {
        ProxyContextPool pool = proxyPool;
        proxyPool = null;
        if (pool != null) {
            try {
                pool.destroy();
            } catch (Throwable e) {
                e.printStackTrace();
            }
        }
        try {
            call("destroy");
        } catch (Throwable e) {
            e.printStackTrace();
        }
        try {
            releaseJS();
        } catch (Throwable e) {
            e.printStackTrace();
        } finally {
            executor.shutdownNow();
        }
    }

    private Object[] proxyMain(Map<String, String> params) throws Exception {
        return "catvod".equals(params.get("from")) ? proxy2(params) : proxy1(params);
    }

    private void initializeProxyPool(String extend) {
        try {
            proxyPool = new ProxyContextPool(PROXY_WORKER_COUNT, extend);
        } catch (Throwable e) {
            proxyPool = null;
            e.printStackTrace();
        }
    }

    private void releaseJS() throws Exception {
        submit(() -> {
            if (global != null) global.destroy();
            if (jsObject != null) jsObject.release();
            if (ctx != null) ctx.destroy();
            return null;
        }).get();
    }

    private void initializeJS() throws Exception {
        RuntimeState state = submit(() -> createRuntime(executor)).get();
        ctx = state.ctx;
        jsObject = state.jsObject;
        global = state.global;
        cat = state.cat;
    }

    private RuntimeState createRuntime(ExecutorService owner) {
        QuickJSContext context = null;
        Global runtimeGlobal = null;
        JSObject object = null;
        try {
            context = QuickJSContext.create();
            context.setConsole(new Console());
            context.evaluate(Asset.read("js/lib/http.js"));
            context.getGlobalObject().setProperty("local", Local.class);
            QuickJSContext runtimeContext = context;
            context.setModuleLoader(new QuickJSContext.BytecodeModuleLoader() {
                @Override
                public String moduleNormalizeName(String baseModuleName, String moduleName) {
                    return UriUtil.resolve(baseModuleName, moduleName);
                }

                @Override
                public byte[] getModuleBytecode(String moduleName) {
                    return runtimeContext.compileModule(Module.get().fetch(moduleName), moduleName);
                }
            });
            runtimeGlobal = Global.create(context, owner);
            try {
                Class<?> clz = dex.loadClass("com.github.catvod.js.Function");
                clz.getDeclaredConstructor(QuickJSContext.class).newInstance(context);
            } catch (Throwable ignored) {
            }
            String spider = "__JS_SPIDER__";
            String globalName = "globalThis." + spider;
            String content = Module.get().fetch(api);
            boolean runtimeCat = content.contains("__jsEvalReturn");
            context.evaluateModule(content.replace(spider, globalName), api);
            context.evaluateModule(String.format(Asset.read("js/lib/spider.js"), api));
            object = (JSObject) context.getProperty(context.getGlobalObject(), spider);
            return new RuntimeState(context, object, runtimeGlobal, runtimeCat);
        } catch (Throwable e) {
            if (runtimeGlobal != null) runtimeGlobal.destroy();
            if (object != null) object.release();
            if (context != null) context.destroy();
            if (e instanceof RuntimeException) throw (RuntimeException) e;
            throw new RuntimeException(e);
        }
    }

    private Object getExt(String ext, QuickJSContext context, boolean runtimeCat) {
        if (!runtimeCat) return Json.isObj(ext) ? context.parse(ext) : ext;
        JSObject obj = context.createNewJSObject();
        obj.setProperty("stype", 3);
        obj.setProperty("skey", siteKey);
        if (!Json.isObj(ext)) obj.setProperty("ext", ext);
        else obj.setProperty("ext", (JSObject) context.parse(ext));
        return obj;
    }

    private Object[] proxy1(Map<String, String> params) throws Exception {
        JSObject obj = submit(() -> JSUtil.toObject(ctx, params)).get();
        JSArray proxy = (JSArray) call("proxy", obj);
        String json = submit(proxy::stringify).get();
        return proxyResult(json);
    }

    private Object[] proxy2(Map<String, String> params) throws Exception {
        String url = params.get("url");
        String header = params.get("header");
        JSArray array = submit(() -> JSUtil.toArray(ctx, Arrays.asList(url.split("/")))).get();
        Object object = submit(() -> ctx.parse(header)).get();
        String proxy = (String) call("proxy", array, object);
        Res res = Res.objectFrom(proxy);
        Object[] result = new Object[3];
        result[0] = res.getCode();
        result[1] = res.getContentType();
        result[2] = res.getStream();
        return result;
    }

    private Object[] proxyResult(String json) throws Exception {
        JSONArray array = new JSONArray(json);
        Map<String, String> headers = array.length() > 3 ? Json.toMap(array.optString(3)) : null;
        boolean base64 = array.length() > 4 && array.optInt(4) == 1;
        Object[] result = new Object[4];
        result[0] = array.optInt(0);
        result[1] = array.optString(1);
        result[2] = getStream(array.opt(2), base64);
        result[3] = headers;
        return result;
    }

    private ByteArrayInputStream getStream(Object o, boolean base64) {
        if (o instanceof byte[]) {
            return new ByteArrayInputStream((byte[]) o);
        } else {
            String content = o.toString();
            if (base64 && content.contains("base64,")) content = content.split("base64,")[1];
            return new ByteArrayInputStream(base64 ? Util.decode(content) : content.getBytes());
        }
    }

    private final class ProxyContextPool {

        private final ArrayDeque<ProxyWorker> available;
        private final List<ProxyWorker> workers;
        private final ReentrantLock lock = new ReentrantLock();
        private final Condition changed = lock.newCondition();
        private boolean closed;
        private int leased;

        private ProxyContextPool(int size, String extend) throws Exception {
            available = new ArrayDeque<>(size);
            workers = new ArrayList<>(size);
            try {
                for (int i = 0; i < size; i++) {
                    ProxyWorker worker = new ProxyWorker(extend);
                    workers.add(worker);
                    available.addLast(worker);
                }
            } catch (Throwable e) {
                destroy();
                throw e;
            }
        }

        private Object[] proxy(Map<String, String> params) throws Exception {
            ProxyWorker worker;
            lock.lockInterruptibly();
            try {
                while (available.isEmpty() && !closed) changed.await();
                if (closed) throw new IllegalStateException("Proxy context pool is closed");
                worker = available.removeFirst();
                leased++;
            } finally {
                lock.unlock();
            }
            try {
                return worker.proxy(new HashMap<>(params));
            } finally {
                boolean destroy = false;
                lock.lock();
                try {
                    leased--;
                    if (closed) {
                        workers.remove(worker);
                        destroy = true;
                    } else {
                        available.addLast(worker);
                    }
                    changed.signalAll();
                } finally {
                    lock.unlock();
                }
                if (destroy) worker.destroy();
            }
        }

        private void destroy() {
            List<ProxyWorker> idle;
            lock.lock();
            try {
                closed = true;
                changed.signalAll();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (leased > 0) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) break;
                    try {
                        changed.awaitNanos(remaining);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
                idle = new ArrayList<>(available);
                available.clear();
                workers.removeAll(idle);
            } finally {
                lock.unlock();
            }
            for (ProxyWorker worker : idle) worker.destroy();
        }
    }

    private final class ProxyWorker {

        private final ExecutorService executor = Executors.newSingleThreadExecutor();
        private final AtomicBoolean destroyed = new AtomicBoolean();
        private RuntimeState state;

        private ProxyWorker(String extend) throws Exception {
            RuntimeState runtime = null;
            try {
                runtime = executor.submit(() -> createRuntime(executor)).get();
                RuntimeState workerRuntime = runtime;
                invoke("init", () -> Async.run(workerRuntime.jsObject, "init", getExt(extend, workerRuntime.ctx, workerRuntime.cat)));
                state = workerRuntime;
            } catch (Throwable e) {
                if (runtime != null) {
                    RuntimeState failed = runtime;
                    try {
                        executor.submit(() -> {
                            releaseRuntime(failed);
                            return null;
                        }).get();
                    } catch (Throwable cleanupError) {
                        cleanupError.printStackTrace();
                    }
                }
                executor.shutdownNow();
                throw e;
            }
        }

        private Object[] proxy(Map<String, String> params) throws Exception {
            return "catvod".equals(params.get("from")) ? proxy2(params) : proxy1(params);
        }

        private Object[] proxy1(Map<String, String> params) throws Exception {
            String json = (String) invoke("proxy", () -> {
                JSObject object = JSUtil.toObject(state.ctx, params);
                CompletableFuture<Object> future = Async.run(state.jsObject, "proxy", object);
                return future.thenApply(value -> value instanceof JSArray ? ((JSArray) value).stringify() : value);
            });
            return proxyResult(json);
        }

        private Object[] proxy2(Map<String, String> params) throws Exception {
            String url = params.get("url");
            String header = params.get("header");
            String proxy = (String) invoke("proxy", () -> {
                JSArray array = JSUtil.toArray(state.ctx, Arrays.asList(url.split("/")));
                Object object = state.ctx.parse(header);
                return Async.run(state.jsObject, "proxy", array, object);
            });
            Res res = Res.objectFrom(proxy);
            Object[] result = new Object[3];
            result[0] = res.getCode();
            result[1] = res.getContentType();
            result[2] = res.getStream();
            return result;
        }

        private Object invoke(String name, Callable<CompletableFuture<Object>> task) throws Exception {
            // The task only creates/calls JS and returns its Promise future. Waiting happens on
            // the HTTP/dispatcher thread, so an async JS callback can re-enter this worker.
            CompletableFuture<Object> future = executor.submit(task).get();
            return future.get();
        }

        private void destroy() {
            if (!destroyed.compareAndSet(false, true)) return;
            try {
                invoke("destroy", () -> Async.run(state.jsObject, "destroy"));
            } catch (Throwable e) {
                e.printStackTrace();
            }
            try {
                executor.submit(() -> {
                    releaseRuntime(state);
                    return null;
                }).get();
            } catch (Throwable e) {
                e.printStackTrace();
            } finally {
                executor.shutdownNow();
            }
        }

        private void releaseRuntime(RuntimeState runtime) {
            if (runtime == null) return;
            try {
                runtime.global.destroy();
            } finally {
                try {
                    runtime.jsObject.release();
                } finally {
                    runtime.ctx.destroy();
                }
            }
        }
    }

    private static final class RuntimeState {

        private final QuickJSContext ctx;
        private final JSObject jsObject;
        private final Global global;
        private final boolean cat;

        private RuntimeState(QuickJSContext ctx, JSObject jsObject, Global global, boolean cat) {
            this.ctx = ctx;
            this.jsObject = jsObject;
            this.global = global;
            this.cat = cat;
        }
    }
}
