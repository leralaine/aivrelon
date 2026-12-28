# aivrelon-80: what was done

Remark 12.7, part one: Change Signature.

Refactor → Change Signature… for the Java method under the cursor: parameters can be reordered, removed, added (with a value for
existing calls after `=`). Before the change it is shown how calls will look. Types of the whole project are not
analyzed, so the action refuses if there is another method with the same name and number of parameters, the method is passed
as `::name`, is named in Kotlin or a removed parameter is used in the body. `@param` comments and the method name do not change.

Checked by a test; not tried in the window.
