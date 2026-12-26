package app.illustsort;

/** Names an error by its type and place in the code. Messages can contain file names, so they are left out. */
final class Problem {
    static String code(Throwable error) {
        StringBuilder out=new StringBuilder();
        for (int depth=0;error!=null && depth<3;depth++,error=error.getCause()) {
            if (depth>0) out.append(" < ");
            out.append(error.getClass().getSimpleName());
            for (StackTraceElement at:error.getStackTrace()) if (at.getClassName().startsWith("app.illustsort.")) {
                String name=at.getClassName().substring("app.illustsort.".length());
                int inner=name.indexOf('$');
                out.append(" @").append(inner<0?name:name.substring(0,inner)).append(':').append(at.getLineNumber());
                break;
            }
        }
        return out.append(" [").append(BuildConfig.VERSION_NAME).append(' ').append(Engine.REVISION).append(']').toString();
    }
    private Problem() {}
}
