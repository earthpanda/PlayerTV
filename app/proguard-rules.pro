# The initial sample uses no JSON/reflection DTOs or vendor entry points.
# Add targeted rules with each future serialization/SDK capability; do not keep all classes.

# DrawableInflater resolves the class name in the card background and focus ring XML.
-keep,allowoptimization class com.ai.playtv.ui.ContinuousCornerDrawable {
    public <init>();
}
