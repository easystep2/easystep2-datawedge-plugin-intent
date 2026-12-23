package com.easystep2.datawedge.plugin.intent;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Html;
import android.util.Log;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

@CapacitorPlugin(name = "IntentShim")
public class IntentShimPlugin extends Plugin {

    private static final String LOG_TAG = "IntentShimPlugin";
    private final Map<String, BroadcastReceiver> receivers = new HashMap<>();
    private PluginCall onNewIntentCall = null;
    private Intent deferredIntent = null;

    @Override
    public void handleOnNewIntent(Intent intent) {
        super.handleOnNewIntent(intent);
        if (onNewIntentCall != null) {
            fireOnNewIntent(intent);
        } else {
            this.deferredIntent = intent;
        }
    }

    @Override
    protected void handleOnDestroy() {
        unregisterAllReceivers();
        super.handleOnDestroy();
    }

    @PluginMethod(returnType = PluginMethod.RETURN_CALLBACK)
    public void onIntent(PluginCall call) {
        call.setKeepAlive(true);
        this.onNewIntentCall = call;
        if (this.deferredIntent != null) {
            fireOnNewIntent(this.deferredIntent);
            this.deferredIntent = null;
        }
    }

    @PluginMethod
    public void sendBroadcast(PluginCall call) {
        try {
            Intent intent = populateIntent(call.getData());
            getContext().sendBroadcast(intent);
            call.resolve();
        } catch (JSONException e) {
            call.reject("Error creating intent: " + e.getMessage());
        }
    }

    @PluginMethod
    public void startActivity(PluginCall call) {
        try {
            Intent intent = populateIntent(call.getData());
            getContext().startActivity(intent);
            call.resolve();
        } catch (JSONException e) {
            call.reject("Error creating intent: " + e.getMessage());
        }
    }

    @PluginMethod
    public void startActivityForResult(PluginCall call) {
        try {
            Intent intent = populateIntent(call.getData());
            startActivityForResult(call, intent, "activityResult");
        } catch (JSONException e) {
            call.reject("Error creating intent: " + e.getMessage());
        }
    }

@ActivityCallback
private void activityResult(PluginCall call, int resultCode, Intent data) {
    JSObject intentJson = getIntentJson(data);
    intentJson.put("requestCode", call.getInt("requestCode", 1));
    intentJson.put("resultCode", resultCode);
    call.resolve(intentJson);
}

    @PluginMethod
    public void registerBroadcastReceiver(PluginCall call) {
        JSObject filters = call.getData();
        JSONArray filterActions = new JSONArray();
        if (filters.has("filterActions")) {
            Object obj = filters.opt("filterActions");
            if (obj instanceof JSONArray) {
                filterActions = (JSONArray) obj;
            }
        }

        if (filterActions == null || filterActions.length() == 0) {
            call.reject("filterActions argument is required.");
            return;
        }

        IntentFilter filter = new IntentFilter();
        String filterKey;
        try {
            for (int i = 0; i < filterActions.length(); i++) {
                filter.addAction(filterActions.getString(i));
            }

            JSONArray filterCategories = new JSONArray();
            if (filters.has("filterCategories")) {
                Object obj = filters.opt("filterCategories");
                if (obj instanceof JSONArray) {
                    filterCategories = (JSONArray) obj;
                }
            }
            if (filterCategories != null) {
                for (int i = 0; i < filterCategories.length(); i++) {
                    filter.addCategory(filterCategories.getString(i));
                }
            }

            JSONArray filterDataSchemes = new JSONArray();
            if (filters.has("filterDataSchemes")) {
                Object obj = filters.opt("filterDataSchemes");
                if (obj instanceof JSONArray) {
                    filterDataSchemes = (JSONArray) obj;
                }
            }
            if (filterDataSchemes != null) {
                for (int i = 0; i < filterDataSchemes.length(); i++) {
                    filter.addDataScheme(filterDataSchemes.getString(i));
                }
            }
            filterKey = filterKey(filterActions, filterCategories, filterDataSchemes);
        } catch (JSONException e) {
            call.reject("Error parsing filters: " + e.getMessage());
            return;
        }

        synchronized (receivers) {
            // Registering the same filter again would deliver every intent twice.
            if (!receivers.containsKey(filterKey)) {
                BroadcastReceiver receiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        JSObject intentJson = getIntentJson(intent);
                        notifyListeners("onIntent", intentJson);
                    }
                };

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    getContext().registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
                } else {
                    getContext().registerReceiver(receiver, filter);
                }
                receivers.put(filterKey, receiver);
            }
        }
        call.resolve();
    }

    @PluginMethod
    public void unregisterBroadcastReceiver(PluginCall call) {
        unregisterAllReceivers();
        call.resolve();
    }

    private void unregisterAllReceivers() {
        synchronized (receivers) {
            for (BroadcastReceiver receiver : receivers.values()) {
                try {
                    getContext().unregisterReceiver(receiver);
                } catch (Exception e) {
                    Log.e(LOG_TAG, "Error unregistering broadcast receiver: " + e.getMessage());
                }
            }
            receivers.clear();
        }
    }

    private static String filterKey(JSONArray... parts) throws JSONException {
        StringBuilder key = new StringBuilder();
        for (JSONArray part : parts) {
            List<String> values = new ArrayList<>();
            if (part != null) {
                for (int i = 0; i < part.length(); i++) {
                    values.add(part.getString(i));
                }
            }
            Collections.sort(values);
            key.append(values).append('|');
        }
        return key.toString();
    }

    @PluginMethod
    public void getIntent(PluginCall call) {
        Intent intent;
        if (this.deferredIntent != null) {
            intent = this.deferredIntent;
            this.deferredIntent = null;
        } else {
            intent = getActivity().getIntent();
        }
        call.resolve(getIntentJson(intent));
    }

    @PluginMethod
    public void sendResult(PluginCall call) {
        Intent result = new Intent();
        JSObject data = call.getData();
        if (data != null && data.has("extras")) {
            try {
                result.putExtras(toBundle(data.getJSObject("extras")));
            } catch (JSONException e) {
                 Log.e(LOG_TAG, "Error converting extras to bundle: " + e.getMessage());
            }
        }
        getActivity().setResult(call.getInt("resultCode", Activity.RESULT_OK), result);
        getActivity().finish();
        call.resolve();
    }

    @PluginMethod
    public void packageExists(PluginCall call) {
        String packageName = call.getString("packageName");
        if (packageName == null) {
            call.reject("packageName argument is required");
            return;
        }
        try {
            getContext().getPackageManager().getPackageInfo(packageName, 0);
            call.resolve(new JSObject().put("exists", true));
        } catch (PackageManager.NameNotFoundException e) {
            call.resolve(new JSObject().put("exists", false));
        }
    }

    private Intent populateIntent(JSObject obj) throws JSONException {
        Intent intent = new Intent();

        if (obj.has("action")) {
            intent.setAction(obj.getString("action"));
        }
        if (obj.has("type")) {
            intent.setType(obj.getString("type"));
        }
        if (obj.has("url")) {
            intent.setData(Uri.parse(obj.getString("url")));
        }
        if (obj.has("package")) {
            intent.setPackage(obj.getString("package"));
        }

        if (obj.has("component")) {
            JSObject component = obj.getJSObject("component");
            String pkg = component.getString("package");
            String cls = component.getString("class");
            if (pkg != null && cls != null) {
                intent.setComponent(new ComponentName(pkg, cls));
            }
        }

        if (obj.has("flags")) {
            JSONArray flags = obj.getJSONArray("flags");
            for (int i = 0; i < flags.length(); i++) {
                intent.addFlags(flags.getInt(i));
            }
        }

        if (obj.has("extras")) {
            intent.putExtras(toBundle(obj.getJSObject("extras")));
        }

        return intent;
    }

    private void fireOnNewIntent(Intent intent) {
        if (this.onNewIntentCall != null) {
            JSObject intentJson = getIntentJson(intent);
            this.onNewIntentCall.resolve(intentJson);
        }
    }

    private JSObject getIntentJson(Intent intent) {
        JSObject json = new JSObject();
        if (intent == null) {
            return json;
        }
        try {
            json.put("action", intent.getAction());
            json.put("data", intent.getDataString());
            json.put("type", intent.getType());
            json.put("package", intent.getPackage());
            json.put("extras", toJsonObject(intent.getExtras()));
            if (intent.getComponent() != null) {
                json.put("component", intent.getComponent().flattenToString());
            }
        } catch (Exception e) {
            Log.e(LOG_TAG, "Error converting intent to JSON: " + e.getMessage());
        }
        return json;
    }

    private static JSObject toJsonObject(Bundle bundle) {
        JSObject json = new JSObject();
        if (bundle == null) {
            return json;
        }
        for (String key : bundle.keySet()) {
            try {
                json.put(key, toJsonValue(bundle.get(key)));
            } catch (JSONException e) {
                Log.e(LOG_TAG, "Cannot convert bundle to JSON: " + e.getMessage(), e);
            }
        }
        return json;
    }

    private static Object toJsonValue(final Object value) throws JSONException {
        if (value == null) {
            return JSONObject.NULL;
        } else if (value instanceof Bundle) {
            return toJsonObject((Bundle) value);
        } else if (value.getClass().isArray()) {
            JSONArray result = new JSONArray();
            int length = Array.getLength(value);
            for (int i = 0; i < length; ++i) {
                result.put(toJsonValue(Array.get(value, i)));
            }
            return result;
        } else if (value instanceof ArrayList<?>) {
            JSONArray result = new JSONArray();
            for (Object item : (ArrayList<?>) value) {
                result.put(toJsonValue(item));
            }
            return result;
        } else if (value instanceof Float || value instanceof Double) {
            // Via the decimal text, so 1.1f does not become 1.100000023841858.
            double number = Double.parseDouble(value.toString());
            // JSON has no NaN or Infinity.
            return Double.isNaN(number) || Double.isInfinite(number) ? value.toString() : (Object) number;
        } else if (value instanceof String ||
                   value instanceof Boolean ||
                   value instanceof Number) {
            return value;
        } else {
            return String.valueOf(value);
        }
    }

    private Bundle toBundle(JSObject obj) throws JSONException {
        Bundle bundle = new Bundle();
        if (obj == null) {
            return bundle;
        }
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            Object value = obj.get(key);

            if (value instanceof String) {
                bundle.putString(key, (String) value);
            } else if (value instanceof Boolean) {
                bundle.putBoolean(key, (Boolean) value);
            } else if (value instanceof Integer) {
                bundle.putInt(key, (Integer) value);
            } else if (value instanceof Long) {
                bundle.putLong(key, (Long) value);
            } else if (value instanceof Double) {
                bundle.putDouble(key, (Double) value);
            } else if (value instanceof JSObject) {
                bundle.putBundle(key, toBundle((JSObject) value));
            } else if (value instanceof JSONObject) {
                // Handle nested JSONObject (obj.get() returns JSONObject, not JSObject)
                bundle.putBundle(key, toBundle(new JSObject(((JSONObject) value).toString())));
            } else if (value instanceof JSONArray) {
                JSONArray array = (JSONArray) value;
                if (array.length() == 0) {
                    Log.w(LOG_TAG, "Extra '" + key + "' is an empty array and is not sent.");
                    continue;
                }
                // The element type is taken from the first item.
                if (array.get(0) instanceof String) {
                    String[] strings = new String[array.length()];
                    for (int i = 0; i < strings.length; i++) {
                        strings[i] = array.getString(i);
                    }
                    bundle.putStringArray(key, strings);
                } else if (array.get(0) instanceof JSONObject) {
                    ArrayList<Bundle> bundles = new ArrayList<>();
                    for (int i = 0; i < array.length(); i++) {
                        bundles.add(toBundle(new JSObject(array.getJSONObject(i).toString())));
                    }
                    // DataWedge reads PLUGIN_CONFIG as a list and every other
                    // bundle array (e.g. APP_LIST) as Bundle[]; same as the Cordova plugin.
                    if ("PLUGIN_CONFIG".equals(key)) {
                        bundle.putParcelableArrayList(key, bundles);
                    } else {
                        bundle.putParcelableArray(key, bundles.toArray(new Bundle[0]));
                    }
                } else {
                    Log.w(LOG_TAG, "Extra '" + key + "' is not sent: only arrays of strings or objects are supported.");
                }
            }
        }
        return bundle;
    }
}
