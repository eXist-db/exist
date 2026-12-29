xquery version "3.1";

(:
 : eXist-db Open Source Native XML Database
 : Copyright (C) 2001 The eXist-db Authors
 :
 : info@exist-db.org
 : http://www.exist-db.org
 :
 : This library is free software; you can redistribute it and/or
 : modify it under the terms of the GNU Lesser General Public
 : License as published by the Free Software Foundation; either
 : version 2.1 of the License, or (at your option) any later version.
 :
 : This library is distributed in the hope that it will be useful,
 : but WITHOUT ANY WARRANTY; without even the implied warranty of
 : MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 : Lesser General Public License for more details.
 :
 : You should have received a copy of the GNU Lesser General Public
 : License along with this library; if not, write to the Free Software
 : Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301  USA
 :)
(:~
 : A range index decides how it compares a value by the domain of its type (#7123), so the types of one domain must give
 : one answer. This runs every numeric type and every type derived from xs:string through the real index, on the range
 : and on the field configuration, and compares each answer with the answer of a collection without an index, which is
 : what XPath says. A type that is handled alone, in a switch or a branch, shows here with its name.
 :)
module namespace tyt="http://exist-db.org/xquery/range/typed-values-types/test";

declare namespace test="http://exist-db.org/xquery/xqsuite";
declare namespace stats="http://exist-db.org/xquery/profiling";

(: every type derived from xs:integer, and decimal, float and double :)
declare variable $tyt:NUMERIC := ("integer", "long", "int", "short", "byte", "unsignedLong", "unsignedInt", "unsignedShort",
    "unsignedByte", "nonNegativeInteger", "positiveInteger", "nonPositiveInteger", "negativeInteger", "decimal", "float",
    "double");

(: xs:string and every type derived from it :)
declare variable $tyt:STRING := ("string", "normalizedString", "token", "language", "NMTOKEN", "Name", "NCName");

declare variable $tyt:NUMERIC-VALUES := ("5", "05", " 5 ", "-1", "100", "200", "3000000000");
declare variable $tyt:STRING-VALUES := ("abc", " abc ", "a b");

declare variable $tyt:NUMERIC-QUERIES := ("= 5", "< 5", "> 100", "= 3000000000", "> 2147483648");
declare variable $tyt:STRING-QUERIES := ("= 'abc'", "= ' abc '", "= 'a b'", "< 'abc'");

declare function tyt:element($type as xs:string) as xs:string {
    "tyt" || lower-case($type)
};

declare function tyt:queries($type as xs:string) as xs:string* {
    if ($type = $tyt:NUMERIC) then $tyt:NUMERIC-QUERIES else $tyt:STRING-QUERIES
};

declare variable $tyt:RANGE-CONFIG :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema">
            <range>{
                for $type in ($tyt:NUMERIC, $tyt:STRING)
                return <create qname="{tyt:element($type)}" type="xs:{$type}"/>
            }</range>
        </index>
    </collection>;

declare variable $tyt:FIELD-CONFIG :=
    <collection xmlns="http://exist-db.org/collection-config/1.0">
        <index xmlns:xs="http://www.w3.org/2001/XMLSchema">
            <range>
                <create qname="tyte">{
                    for $type in ($tyt:NUMERIC, $tyt:STRING)
                    return <field name="tytf{lower-case($type)}" match="{tyt:element($type)}" type="xs:{$type}"/>
                }</create>
            </range>
        </index>
    </collection>;

declare variable $tyt:DOCUMENT :=
    <tytroot>{
        for $type in ($tyt:NUMERIC, $tyt:STRING)
        let $values := if ($type = $tyt:NUMERIC) then $tyt:NUMERIC-VALUES else $tyt:STRING-VALUES
        for $value at $i in $values
        return <tyte tytid="{$i}">{ element { tyt:element($type) } { $value } }</tyte>
    }</tytroot>;

declare
    %test:setUp
function tyt:setup() {
    xmldb:create-collection("/db/system", "config"),
    xmldb:create-collection("/db/system/config", "db"),
    xmldb:create-collection("/db/system/config/db", "tyt-range"),
    xmldb:create-collection("/db/system/config/db", "tyt-field"),
    xmldb:store("/db/system/config/db/tyt-range", "collection.xconf", $tyt:RANGE-CONFIG),
    xmldb:store("/db/system/config/db/tyt-field", "collection.xconf", $tyt:FIELD-CONFIG),
    for $c in ("none", "range", "field")
    return (xmldb:create-collection("/db", "tyt-" || $c), xmldb:store("/db/tyt-" || $c, "types.xml", $tyt:DOCUMENT))
};

declare
    %test:tearDown
function tyt:tearDown() {
    for $c in ("none", "range", "field") return xmldb:remove("/db/tyt-" || $c),
    xmldb:remove("/db/system/config/db/tyt-range"),
    xmldb:remove("/db/system/config/db/tyt-field")
};

declare function tyt:answer($collection as xs:string, $type as xs:string, $query as xs:string) as xs:string {
    util:eval("string-join(collection('/db/tyt-" || $collection || "')//tyte[" || tyt:element($type) || " " || $query || "]/@tytid, ' ')")
};

(: the answers of the collection without an index are the answers: each query finds something, or the comparison proves nothing :)
declare
    %test:assertEquals("")
function tyt:every-query-finds-something() {
    string-join(
        for $type in ($tyt:NUMERIC, $tyt:STRING), $query in tyt:queries($type)
        where tyt:answer("none", $type, $query) = ""
        return $type || " " || $query,
        "; ")
};

declare
    %test:assertEquals("")
function tyt:every-type-gives-the-answer-of-no-index() {
    string-join(
        for $type in ($tyt:NUMERIC, $tyt:STRING), $collection in ("range", "field"), $query in tyt:queries($type)
        where tyt:answer($collection, $type, $query) ne tyt:answer("none", $type, $query)
        return $type || " on " || $collection || " " || $query,
        "; ")
};

(: The index answers a lookup of each of the 23 types, on both configurations: 46 optimized lookups and no other. The queries are
 : written out: a query given to util:eval is not recorded in the statistics of the test. :)
declare
    %test:stats
    %test:assertXPath("count($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED']) eq 46 and empty($result//stats:index[@optimization-level ne 'OPTIMIZED'])")
function tyt:every-type-is-answered-by-the-index() {
        count(collection("/db/tyt-range")//tyte[tytinteger = 5]),
        count(collection("/db/tyt-field")//tyte[tytinteger = 5]),
        count(collection("/db/tyt-range")//tyte[tytlong = 5]),
        count(collection("/db/tyt-field")//tyte[tytlong = 5]),
        count(collection("/db/tyt-range")//tyte[tytint = 5]),
        count(collection("/db/tyt-field")//tyte[tytint = 5]),
        count(collection("/db/tyt-range")//tyte[tytshort = 5]),
        count(collection("/db/tyt-field")//tyte[tytshort = 5]),
        count(collection("/db/tyt-range")//tyte[tytbyte = 5]),
        count(collection("/db/tyt-field")//tyte[tytbyte = 5]),
        count(collection("/db/tyt-range")//tyte[tytunsignedlong = 5]),
        count(collection("/db/tyt-field")//tyte[tytunsignedlong = 5]),
        count(collection("/db/tyt-range")//tyte[tytunsignedint = 5]),
        count(collection("/db/tyt-field")//tyte[tytunsignedint = 5]),
        count(collection("/db/tyt-range")//tyte[tytunsignedshort = 5]),
        count(collection("/db/tyt-field")//tyte[tytunsignedshort = 5]),
        count(collection("/db/tyt-range")//tyte[tytunsignedbyte = 5]),
        count(collection("/db/tyt-field")//tyte[tytunsignedbyte = 5]),
        count(collection("/db/tyt-range")//tyte[tytnonnegativeinteger = 5]),
        count(collection("/db/tyt-field")//tyte[tytnonnegativeinteger = 5]),
        count(collection("/db/tyt-range")//tyte[tytpositiveinteger = 5]),
        count(collection("/db/tyt-field")//tyte[tytpositiveinteger = 5]),
        count(collection("/db/tyt-range")//tyte[tytnonpositiveinteger = 5]),
        count(collection("/db/tyt-field")//tyte[tytnonpositiveinteger = 5]),
        count(collection("/db/tyt-range")//tyte[tytnegativeinteger = 5]),
        count(collection("/db/tyt-field")//tyte[tytnegativeinteger = 5]),
        count(collection("/db/tyt-range")//tyte[tytdecimal = 5]),
        count(collection("/db/tyt-field")//tyte[tytdecimal = 5]),
        count(collection("/db/tyt-range")//tyte[tytfloat = 5]),
        count(collection("/db/tyt-field")//tyte[tytfloat = 5]),
        count(collection("/db/tyt-range")//tyte[tytdouble = 5]),
        count(collection("/db/tyt-field")//tyte[tytdouble = 5]),
        count(collection("/db/tyt-range")//tyte[tytstring = 'abc']),
        count(collection("/db/tyt-field")//tyte[tytstring = 'abc']),
        count(collection("/db/tyt-range")//tyte[tytnormalizedstring = 'abc']),
        count(collection("/db/tyt-field")//tyte[tytnormalizedstring = 'abc']),
        count(collection("/db/tyt-range")//tyte[tyttoken = 'abc']),
        count(collection("/db/tyt-field")//tyte[tyttoken = 'abc']),
        count(collection("/db/tyt-range")//tyte[tytlanguage = 'abc']),
        count(collection("/db/tyt-field")//tyte[tytlanguage = 'abc']),
        count(collection("/db/tyt-range")//tyte[tytnmtoken = 'abc']),
        count(collection("/db/tyt-field")//tyte[tytnmtoken = 'abc']),
        count(collection("/db/tyt-range")//tyte[tytname = 'abc']),
        count(collection("/db/tyt-field")//tyte[tytname = 'abc']),
        count(collection("/db/tyt-range")//tyte[tytncname = 'abc']),
        count(collection("/db/tyt-field")//tyte[tytncname = 'abc'])
};
